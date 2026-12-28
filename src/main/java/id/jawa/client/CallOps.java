package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.feature.call.CallMedia;
import id.jawa.feature.call.CallSignaling;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageSender;
import id.jawa.feature.signal.PqxdhSession;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

final class CallOps {

    private final JaWaClient c;

    CallOps(JaWaClient c) {
        this.c = c;
    }

    public List<CallSignaling.Info> activeCalls() {
        return List.copyOf(c.activeCallMap.values());
    }

    String ownCallCreator() {
        if (c.creds != null && c.creds.meLid != null && !c.creds.meLid.isBlank()) {
            Jid lid = Jid.parse(c.creds.meLid);
            if (lid != null) return lid.user() + ":" + lid.device() + "@lid";
        }
        Jid me = c.creds == null ? null : Jid.parse(c.creds.meJid);
        if (me == null) throw new IllegalStateException("Not logged in");
        return me.user() + ":" + me.device() + "@" + Jid.SERVER_WHATSAPP;
    }

    CompletableFuture<String> resolveCallPeer(String peerJid) {
        return resolveCallPeer(peerJid, c.identityOps::fetchLidForPn);
    }

    CompletableFuture<String> resolveCallPeer(String peerJid,
            Function<String, CompletableFuture<Optional<String>>> lidLookup) {
        String bare = Jid.bare(peerJid);
        if (bare == null) throw new IllegalArgumentException("invalid peer JID");
        if (IdentityManager.isLid(bare)) return CompletableFuture.completedFuture(bare);
        var cached = c.identityManager.lidForPn(bare);
        if (cached.isPresent()) return CompletableFuture.completedFuture(cached.get());
        return lidLookup.apply(bare).thenApply(lid -> lid.orElse(bare));
    }

    public CompletableFuture<CallSignaling.Info> startCall(String peerJid, boolean video) {
        if (c.creds == null || c.creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return resolveCallPeer(peerJid).thenCompose(peer -> startCallToPeer(peer, video));
    }

    private CompletableFuture<CallSignaling.Info> startCallToPeer(String peer, boolean video) {
        String creator = ownCallCreator();
        String callId = CallSignaling.newCallId();
        byte[] callKey = CallSignaling.newCallKey();
        return c.identityOps.queryDevices(List.of(peer)).thenCompose(devicesMap -> {
            var devices = devicesMap.getOrDefault(peer, List.of());
            if (devices.isEmpty()) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("no devices found for " + peer));
            }
            Jid base = Jid.parse(peer);
            List<String> deviceJids = new ArrayList<>();
            for (var d : devices) {
                deviceJids.add(d.asJid(base.user(), base.server()).asString());
            }
            return c.identityOps.fetchBundlesAndInstallSessions(deviceJids).thenApply(addresses -> {
                c.messageSendLock.lock();
                try {
                    var keyNode = MessageSender.buildCallKeyNode(
                        c.protocolStore, deviceJids,
                        CallSignaling.callKeyMessage(callKey));
                    byte[] privacy = null;
                    if (c.privacyOps.privacyTokenEligible(peer)) {
                        privacy = c.identityManager.validPrivacyToken(peer)
                            .filter(PrivacyToken::hasToken)
                            .map(PrivacyToken::token).orElse(null);
                    }
                    byte[] deviceIdentity = keyNode.includeDeviceIdentity()
                        && c.creds.account != null
                        ? MessageSender.encodeDeviceIdentityForSend(c.creds.account)
                        : null;
                    String offerStanzaId = c.connectionOps.generateMessageId();
                    c.pendingCallAckMap.put(offerStanzaId, callId);
                    c.callDestinationMap.put(callId, List.copyOf(deviceJids));
                    c.messageOps.send(CallSignaling.offer(offerStanzaId, peer, callId,
                        creator, video, privacy, keyNode.node(), deviceIdentity));
                    CallSignaling.Info info = new CallSignaling.Info(callId, peer,
                        creator, true, video, CallSignaling.State.OUTGOING, callKey);
                    c.activeCallMap.put(callId, info);
                    JaWaClient.LOG.info("Sent call offer id={} to={} video={} devices={}",
                        callId, peer, video, deviceJids.size());
                    return info;
                } finally {
                    c.messageSendLock.unlock();
                }
            });
        });
    }

    CallSignaling.Info requireCall(String callId) {
        CallSignaling.Info info = c.activeCallMap.get(callId);
        if (info == null) throw new IllegalStateException("unknown call " + callId);
        return info;
    }

    public CompletableFuture<Void> preacceptCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        c.messageOps.send(CallSignaling.preaccept(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator(), info.video()));
        c.activeCallMap.put(callId, info.withState(CallSignaling.State.RINGING));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> acceptCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        c.messageOps.send(CallSignaling.accept(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator(), info.video()));
        c.activeCallMap.put(callId, info.withState(CallSignaling.State.ACCEPTED));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> rejectCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        c.messageOps.send(CallSignaling.reject(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator()));
        c.activeCallMap.remove(callId);
        closeCallMedia(callId);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> rejectCall(String callFrom, String callId) {
        if (c.creds == null || c.creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        String cleanFrom = Jid.bare(callFrom);
        CallSignaling.Info info = c.activeCallMap.remove(callId);
        String creator = info != null ? info.creator() : cleanFrom;
        c.messageOps.send(CallSignaling.reject(c.connectionOps.generateMessageId(), cleanFrom, callId, creator));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> terminateCall(String callId, String reason) {
        CallSignaling.Info info = requireCall(callId);
        c.messageOps.send(CallSignaling.terminate(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator(), reason));
        c.activeCallMap.remove(callId);
        closeCallMedia(callId);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> muteCall(String callId, boolean muted) {
        CallSignaling.Info info = requireCall(callId);
        c.messageOps.send(CallSignaling.mute(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator(), muted));
        return CompletableFuture.completedFuture(null);
    }

    public CallMedia.Relay callRelay(String callId) {
        return c.callRelayMap.get(callId);
    }

    public CompletableFuture<CallMedia.Session> startCallMedia(
            String callId, CallMedia.Listener listener) {
        CallSignaling.Info info = requireCall(callId);
        CallMedia.Relay relay = c.callRelayMap.get(callId);
        if (relay == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("relay allocation not received for " + callId));
        }
        if (info.callKey() == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("call key not available for " + callId));
        }
        CallMedia.Session existing = c.callMediaMap.get(callId);
        if (existing != null) return CompletableFuture.completedFuture(existing);
        try {
            String self = info.outgoing() ? info.creator() : ownCallCreator();
            String peer = info.outgoing() ? info.peerJid() : info.creator();
            CallMedia.Listener wrapped = new CallMedia.Listener() {
                @Override public void onReady(CallMedia.Endpoint endpoint) {
                    sendCallRelayLatency(callId);
                    if (listener != null) listener.onReady(endpoint);
                }
                @Override public void onFrame(byte[] frame, int sequence,
                                              long timestamp, int ssrc) {
                    if (listener != null) listener.onFrame(frame, sequence, timestamp, ssrc);
                }
                @Override public void onRtcp(byte[] packet) {
                    if (listener != null) listener.onRtcp(packet);
                }
                @Override public void onAllocateError(int code, String reason) {
                    if (listener != null) listener.onAllocateError(code, reason);
                }
                @Override public void onError(Throwable error) {
                    if (listener != null) listener.onError(error);
                }
            };
            CallMedia.Session session = CallMedia.Session.open(callId, self, peer,
                info.callKey(), relay, wrapped);
            c.callMediaMap.put(callId, session);
            session.start();
            return CompletableFuture.completedFuture(session);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CallMedia.Session callMedia(String callId) {
        return c.callMediaMap.get(callId);
    }

    public void sendCallRelayLatency(String callId) {
        CallSignaling.Info info = c.activeCallMap.get(callId);
        CallMedia.Session session = c.callMediaMap.get(callId);
        if (info == null || session == null || !session.ready()) return;
        List<String> destinations = c.callRelayLatencySent.add(callId)
            ? c.callDestinationMap.get(callId) : null;
        c.messageOps.send(CallSignaling.relayLatency(c.connectionOps.generateMessageId(), info.peerJid(),
            callId, info.creator(), session.endpoint(), session.rttMs(),
            destinations));
    }

    void closeCallMedia(String callId) {
        CallMedia.Session session = c.callMediaMap.remove(callId);
        if (session != null) session.close();
        c.callRelayMap.remove(callId);
        c.callDestinationMap.remove(callId);
        c.callRelayLatencySent.remove(callId);
    }

    void handleCallStanza(BinaryNode node) {
        CallSignaling.Event event = CallSignaling.parse(node);
        if (event == null) return;
        try { c.retryOps.sendAck(node); } catch (Throwable t) {
            JaWaClient.LOG.warn("Failed to ack call stanza", t);
        }
        CallMedia.Relay stanzaRelay = CallMedia.parseRelay(node);
        if (stanzaRelay != null && event.callId() != null) {
            c.callRelayMap.put(event.callId(), stanzaRelay);
            try {
                c.listener.onCallRelay(event.callId(), stanzaRelay);
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to dispatch onCallRelay", t);
            }
        }
        if (event.kind() == CallSignaling.Kind.OFFER) {
            try { c.messageOps.send(CallSignaling.offerReceipt(event)); } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to send call offer receipt", t);
            }
            byte[] callKey = decryptCallKey(event);
            c.activeCallMap.put(event.callId(), new CallSignaling.Info(
                event.callId(), Jid.bare(event.from()), event.creator(),
                false, event.video(), CallSignaling.State.INCOMING, callKey));
        } else if (event.callId() != null) {
            CallSignaling.Info info = c.activeCallMap.get(event.callId());
            if (info != null) {
                switch (event.kind()) {
                    case PREACCEPT -> {
                        c.activeCallMap.put(event.callId(),
                            info.withState(CallSignaling.State.RINGING));
                        sendCallRelayLatency(event.callId());
                    }
                    case RELAY_LATENCY -> sendCallRelayLatency(event.callId());
                    case ACCEPT -> {
                        c.activeCallMap.put(event.callId(),
                            info.withState(CallSignaling.State.ACCEPTED));
                        CallMedia.Session session = c.callMediaMap.get(event.callId());
                        if (session != null && event.from() != null) {
                            session.updatePeer(event.from());
                        }
                        try {
                            c.messageOps.send(CallSignaling.mute(c.connectionOps.generateMessageId(),
                                info.peerJid(), event.callId(), info.creator(), false));
                        } catch (Throwable t) {
                            JaWaClient.LOG.warn("Failed to send call mute state", t);
                        }
                    }
                    case REJECT, TERMINATE -> {
                        c.activeCallMap.remove(event.callId());
                        closeCallMedia(event.callId());
                    }
                    default -> {}
                }
            }
        }
        JaWaClient.LOG.info("Call {} id={} from={} video={}", event.kind(),
            event.callId(), event.from(), event.video());
        try {
            c.listener.onCall(event);
        } catch (Throwable t) {
            JaWaClient.LOG.warn("Failed to dispatch onCall", t);
        }
    }

    byte[] decryptCallKey(CallSignaling.Event event) {
        try {
            BinaryNode action = event.raw().childrenList().stream()
                .filter(c -> "offer".equals(c.tag())).findFirst().orElse(null);
            if (action == null) return null;
            BinaryNode enc = action.child("enc");
            if (enc == null) {
                BinaryNode destination = action.child("destination");
                if (destination != null) {
                    for (BinaryNode to : destination.children("to")) {
                        enc = to.child("enc");
                        if (enc != null) break;
                    }
                }
            }
            if (enc == null || enc.bytesContent() == null) return null;
            Jid sender = Jid.parse(event.creator());
            if (sender == null) sender = Jid.parse(event.from());
            if (sender == null) return null;
            var addr = SessionBootstrap.addressFor(sender);
            String encType = enc.attr("type", "");
            byte[] ciphertext = enc.bytesContent();
            boolean pqMessage = c.creds != null && c.kyberPreKeyStore != null
                && c.sessionStorage != null
                && ("pkmsg".equals(encType) || "msg".equals(encType))
                && ("pq".equals(enc.attr("session_type"))
                    || (ciphertext.length > 0 && (ciphertext[0] & 0xff) == 0x44));
            byte[] padded = pqMessage
                ? PqxdhSession.decrypt(c.sessionStorage, c.creds, c.kyberPreKeyStore,
                    preKeyId -> {
                        try {
                            var record = c.protocolStore.loadPreKey(preKeyId);
                            var pair = record.getKeyPair();
                            return new id.jawa.protocol.crypto.KeyPair25519(
                                pair.getPrivateKey().serialize(),
                                id.jawa.protocol.crypto.Curve25519.stripType(
                                    pair.getPublicKey().serialize()));
                        } catch (Exception e) {
                            return null;
                        }
                    }, sender, encType, ciphertext)
                : switch (encType) {
                case "pkmsg" -> new org.whispersystems.libsignal.SessionCipher(
                    c.protocolStore, addr).decrypt(
                    new org.whispersystems.libsignal.protocol.PreKeySignalMessage(
                        enc.bytesContent()));
                case "msg" -> new org.whispersystems.libsignal.SessionCipher(
                    c.protocolStore, addr).decrypt(
                    new org.whispersystems.libsignal.protocol.SignalMessage(
                        enc.bytesContent()));
                default -> null;
                };
            if (padded == null) return null;
            Wa.Message message = Wa.Message.parseFrom(MessageEncoder.unpad(padded));
            return CallSignaling.extractCallKey(message);
        } catch (Throwable t) {
            JaWaClient.LOG.warn("Failed to decrypt call key for {}: {}", event.callId(), t.toString());
            return null;
        }
    }
}
