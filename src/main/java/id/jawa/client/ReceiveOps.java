package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.Receipt;
import id.jawa.event.TypedEvents;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.call.CallMedia;
import id.jawa.feature.business.CatalogWrite;
import id.jawa.feature.identity.PrivacyTokenStanzas;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.scheduled.ScheduledMessages;
import id.jawa.feature.pairing.PairingHandler;
import id.jawa.feature.pairing.PasskeyPairing;
import id.jawa.feature.status.StatusMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

final class ReceiveOps {

    private final JaWaClient c;

    ReceiveOps(JaWaClient c) {
        this.c = c;
    }

    void handlePasskeyPrologueRequest(BinaryNode node) {
        if (!Jid.SERVER_WHATSAPP.equals(node.attr("from"))) {
            JaWaClient.LOG.warn("Ignoring passkey notification from non-server JID {}",
                node.attr("from"));
            return;
        }
        Thread.ofVirtual().name("jawa-passkey").start(() -> {
            try {
                PasskeyPairing.RequestOptions options;
                try {
                    options = PasskeyPairing.parseRequestOptions(node);
                } catch (Throwable parseError) {
                    BinaryNode resp = c.connectionOps.sendIqAsync(
                        PasskeyPairing.buildGetRequestOptionsIq(c.connectionOps.newIqId())).join();
                    if ("error".equals(resp.attr("type"))) throw parseError;
                    options = PasskeyPairing.parseRequestOptions(resp);
                }
                c.passkeyPairing.stashHandoffKey(c.creds.advSecretKey);
                c.creds.advSecretKey = Bytes.random(32);
                try { c.store.save(c.creds); }
                catch (Exception e) { JaWaClient.LOG.warn("save creds after ADV rotation failed", e); }
                PasskeyPairing.AssertionSigner signer = c.passkeyAssertionSigner;
                try { c.listener.onPasskeyRequest(options, signer != null); }
                catch (Throwable t) { JaWaClient.LOG.warn("listener.onPasskeyRequest threw", t); }
                if (signer == null) {
                    JaWaClient.LOG.warn("Passkey linking required but no assertion signer configured");
                    return;
                }
                PasskeyPairing.Assertion assertion = signer.sign(options).join();
                c.connectionOps.sendPasskeyResponse(assertion).join();
                JaWaClient.LOG.info("Passkey prologue sent, waiting for continuation");
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Passkey prologue failed", t);
                try { c.listener.onPasskeyError(t, false); }
                catch (Throwable ignored) {}
            }
        });
    }

    void handlePasskeyContinuation(BinaryNode node) {
        if (!Jid.SERVER_WHATSAPP.equals(node.attr("from"))) {
            JaWaClient.LOG.warn("Ignoring passkey continuation from non-server JID {}",
                node.attr("from"));
            return;
        }
        Thread.ofVirtual().name("jawa-passkey-continuation").start(() -> {
            try {
                PasskeyPairing.Confirmation confirmation =
                    c.passkeyPairing.handleContinuation(node);
                BinaryNode resp = c.connectionOps.sendIqAsync(
                    c.passkeyPairing.buildNonceIq(c.connectionOps.newIqId())).join();
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("companion nonce rejected: " + resp);
                }
                try { c.listener.onPasskeyConfirmation(confirmation); }
                catch (Throwable t) { JaWaClient.LOG.warn("listener.onPasskeyConfirmation threw", t); }
                if (confirmation.skipHandoffUX() && c.autoPasskeyConfirmation) {
                    c.connectionOps.sendPasskeyConfirmation().join();
                    JaWaClient.LOG.info("Passkey linking confirmed via handoff proof");
                }
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Passkey continuation failed", t);
                try { c.listener.onPasskeyError(t, true); }
                catch (Throwable ignored) {}
            }
        });
    }

    void handleFailure(BinaryNode node) {
        String reason = node.attr("reason", "");
        String location = node.attr("location", "");
        JaWaClient.TerminationReason cat;
        boolean permanent;
        switch (reason) {
            case "401" -> { cat = JaWaClient.TerminationReason.REVOKED;          permanent = true;  }
            case "405" -> { cat = JaWaClient.TerminationReason.VERSION_OBSOLETE; permanent = true;  }
            case "403", "co_block", "banned" -> {
                                cat = JaWaClient.TerminationReason.BANNED;        permanent = true;  }
            case "500", "503", "504" -> {
                                cat = JaWaClient.TerminationReason.TRANSIENT;     permanent = false; }
            default     -> { cat = JaWaClient.TerminationReason.UNKNOWN;          permanent = true;  }
        }
        JaWaClient.LOG.warn("Server <failure> reason={} location={} -> {} (permanent={})",
            reason, location, cat, permanent);
        if (permanent) c.terminated.set(true);
        String detail = "reason=" + reason + (location.isEmpty() ? "" : " location=" + location);
        try { c.listener.onTerminated(cat, detail, permanent); }
        catch (Throwable t) { JaWaClient.LOG.warn("listener.onTerminated threw", t); }
        try { c.listener.onError(new IllegalStateException("server rejected session: " + detail)); }
        catch (Throwable t) { JaWaClient.LOG.warn("listener.onError threw", t); }
    }

    void handleStreamError(BinaryNode node) {
        BinaryNode conflict = node.child("conflict");
        if (conflict != null) {
            String type = conflict.attr("type", "");
            JaWaClient.LOG.warn("Stream error: conflict type={}: another session for this device is active", type);

            c.terminated.set(true);
            try { c.listener.onTerminated(JaWaClient.TerminationReason.REPLACED, "conflict type=" + type, true); }
            catch (Throwable t) { JaWaClient.LOG.warn("listener.onTerminated threw", t); }
            return;
        }
        JaWaClient.LOG.warn("Stream error: {} (treating as transient)", node);
        try { c.listener.onTerminated(JaWaClient.TerminationReason.TRANSIENT, "stream:error " + node, false); }
        catch (Throwable t) { JaWaClient.LOG.warn("listener.onTerminated threw", t); }
    }

    boolean handleStanza(BinaryNode node, PairingHandler pair) throws Exception {
        if ("stream:error".equals(node.tag())) {
            String code = node.attr("code");
            if ("515".equals(code)) {

                JaWaClient.LOG.info("Server requested restart (code=515): expected after pairing; reconnect to enter steady state");
            } else {
                handleStreamError(node);
            }
            return true;
        }
        if ("xmlstreamend".equals(node.tag())) {
            JaWaClient.LOG.debug("Server sent stream end");
            return true;
        }
        if ("ib".equals(node.tag())) {
            BinaryNode offlinePreview = node.child("offline_preview");
            if (offlinePreview != null) {
                JaWaClient.LOG.info("Server offline sync preview: count={} message={}",
                    offlinePreview.attr("count"), offlinePreview.attr("message"));
            }
            BinaryNode offline = node.child("offline");
            if (offline != null) {
                JaWaClient.LOG.info("Server offline sync completed: count={}", offline.attr("count"));
            }
            return true;
        }
        if ("success".equals(node.tag())) {
            c.connectedAtEpochSec = System.currentTimeMillis() / 1000L;
            JaWaClient.LOG.info("Login successful: meJid={} lid={} platform={}",
                node.attr("jid", c.creds.meJid),
                node.attr("lid", c.creds.meLid),
                node.attr("platform", c.creds.platform));
            c.reconnectAttempts.set(0);
            c.connectionOps.sendActivePassive();
            c.profileOps.sendPresenceAvailable();
            c.listener.onConnected();
            c.retryOps.fetchAbProps().exceptionally(err -> {
                JaWaClient.LOG.warn("AB props sync failed: {}", err.toString());
                return null;
            });
            c.mediaOps.uploadPreKeys();
            c.mediaOps.uploadKyberPreKeys();
            return true;
        }
        if ("failure".equals(node.tag())) {
            handleFailure(node);
            return true;
        }

        if ("notification".equals(node.tag())
                && node.child("link_code_companion_reg") != null
                && c.pairCodeHandler != null) {
            try {
                BinaryNode finish = c.pairCodeHandler.buildCompanionFinish(c.connectionOps.newIqId(), node);
                if (finish != null) {
                    c.connectionOps.sendIq(finish, resp -> JaWaClient.LOG.info(
                        "companion_finish IQ response type={}", resp.attr("type")));
                    JaWaClient.LOG.info("Sent companion_finish IQ");
                }
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to handle link_code notification", t);
            }
        }

        if ("ack".equals(node.tag())) {
            String ackId = node.attr("id");
            String dmRecipient = ackId == null ? null : c.pendingDmRecipients.remove(ackId);
            if (dmRecipient != null && "463".equals(node.attr("error"))) {
                JaWaClient.LOG.warn("DM to {} rejected with 463; issuing privacy token for future sends",
                    dmRecipient);
                c.privacyOps.issuePrivacyTokens(List.of(dmRecipient));
            }
            if ("call".equals(node.attr("class"))) {
                String callId = ackId == null ? null : c.pendingCallAckMap.remove(ackId);
                CallMedia.Relay relay = CallMedia.parseRelay(node);
                if (relay != null) {
                    if (callId == null) callId = relay.callId();
                    if (callId != null) {
                        c.callRelayMap.put(callId, relay);
                        try {
                            c.listener.onCallRelay(callId, relay);
                        } catch (Throwable t) {
                            JaWaClient.LOG.warn("Failed to dispatch onCallRelay", t);
                        }
                    }
                }
            }
            String from = node.attr("from");
            String phash = node.attr("phash");
            if (from != null && phash != null && !phash.isEmpty()) {
                String existing = c.groupPhashMap.get(from);
                if (existing != null && !existing.equals(phash)) {
                    JaWaClient.LOG.warn("Participant list hash mismatch for {} (local={} server={}) - invalidating group cache",
                        from, existing, phash);
                    c.groupCache.remove(from);
                    c.groupPhashMap.remove(from);
                }
            }
            try {
                c.listener.onAck(node);
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to dispatch onAck", t);
            }
            return true;
        }

        if ("notification".equals(node.tag()) || "receipt".equals(node.tag())) {
            try { c.retryOps.sendAck(node); }
            catch (Throwable t) { JaWaClient.LOG.warn("Failed to ack {}", node.tag(), t); }
            if ("notification".equals(node.tag())) {
                String type = node.attr("type");
                String from = node.attr("from");
                if ("privacy_token".equals(type)) {
                    c.identityOps.learnIdentityPair(node.attr("sender_lid"), from,
                        LidMapping.Source.SERVER_NOTIFICATION);
                    for (var received : PrivacyTokenStanzas.parseNotification(node)) {
                        c.identityManager.storePrivacyToken(
                            received.jid(), received.token(), received.timestamp());
                    }
                }
                if ("mediaretry".equals(type)) {
                    c.mediaOps.handleMediaRetryNotification(node);
                }
                String businessNonce = CatalogWrite.nonceFromNotification(node);
                if (businessNonce != null) {
                    CompletableFuture<String> waiter = c.businessNonceWaiter;
                    if (waiter != null) waiter.complete(businessNonce);
                }
                TypedEvents.GroupParticipantEvent groupEvent =
                    TypedEvents.groupEvent(node);
                if (groupEvent != null) {
                    if (groupEvent.action() == TypedEvents.GroupAction.ADD
                            || groupEvent.action() == TypedEvents.GroupAction.REMOVE
                            || groupEvent.action() == TypedEvents.GroupAction.LEAVE) {
                        GroupSender.rotateOwnSenderKey(
                            c.senderKeyStore, c.creds, groupEvent.groupJid());
                        c.groupCache.remove(groupEvent.groupJid());
                        c.groupPhashMap.remove(groupEvent.groupJid());
                    }
                    try { c.listener.onGroupParticipants(groupEvent); }
                    catch (Throwable t) {
                        JaWaClient.LOG.warn("listener.onGroupParticipants threw", t);
                    }
                }
                BinaryNode mexUpdate = node.child("update");
                if (mexUpdate != null && mexUpdate.attr("op_name") != null) {
                    c.retryOps.handleScheduledNotification(mexUpdate.attr("op_name"),
                        mexUpdate.textContent());
                }
                if ("passkey_prologue_request".equals(type)) {
                    handlePasskeyPrologueRequest(node);
                }
                if ("crsc_continuation".equals(type)) {
                    handlePasskeyContinuation(node);
                }
                if ("devices".equals(type) && from != null) {
                    c.deviceCache.remove(from);
                    Jid j = Jid.parse(from);
                    if (j != null) {
                        c.deviceCache.remove(j.user() + "@" + j.server());
                    }
                    for (String groupJid : c.groupCache.keySet()) {
                        GroupSender.rotateOwnSenderKey(c.senderKeyStore, c.creds, groupJid);
                    }
                    JaWaClient.LOG.debug("Invalidated deviceCache for {}", from);
                } else if ("w:g2".equals(node.attr("xmlns")) && from != null && from.endsWith("@g.us")) {
                    c.groupCache.remove(from);
                    c.groupPhashMap.remove(from);
                    BinaryNode ephChild = node.child("ephemeral");
                    if (ephChild != null) {
                        try {
                            int exp = Integer.parseInt(ephChild.attr("expiration"));
                            if (exp > 0) {
                                c.chatEphemeralTimers.put(from, exp);
                            } else {
                                c.chatEphemeralTimers.remove(from);
                            }
                        } catch (Exception ignored) {}
                    } else if (node.child("not_ephemeral") != null) {
                        c.chatEphemeralTimers.remove(from);
                    }
                    JaWaClient.LOG.debug("Invalidated groupCache for {}", from);
                }
            } else if ("receipt".equals(node.tag())) {
                try {
                    Receipt parsed = Receipt.parse(node);
                    if (parsed != null) c.listener.onReceipt(parsed);
                } catch (Throwable t) {
                    JaWaClient.LOG.warn("Failed to dispatch onReceipt", t);
                }
                if ("server-error".equals(node.attr("type"))) {
                    c.mediaOps.handleMediaRetryNotification(node);
                }
                if ("retry".equals(node.attr("type")) && c.autoRetryResend) {
                    BinaryNode receiptNode = node;
                    Thread.ofVirtual().name("jawa-retry-resend").start(() -> {
                        try {
                            c.retryOps.handleRetryReceipt(receiptNode);
                        } catch (Throwable t) {
                            JaWaClient.LOG.warn("Failed to handle retry receipt", t);
                        }
                    });
                }
            }
            return false;
        }

        if ("presence".equals(node.tag()) || "chatstate".equals(node.tag())) {
            TypedEvents.PresenceEvent event = TypedEvents.presenceEvent(node);
            if (event != null) {
                try { c.listener.onPresence(event); }
                catch (Throwable t) { JaWaClient.LOG.warn("listener.onPresence threw", t); }
            }
            return false;
        }

        if ("call".equals(node.tag())) {
            c.callOps.handleCallStanza(node);
            return false;
        }

        if ("message".equals(node.tag())) {
            handleInboundMessage(node);
            return true;
        }

        if ("status".equals(node.tag())) {
            StatusMessages.StatusKind kind = StatusMessages.classify(node);
            if (kind == StatusMessages.StatusKind.PERSONAL
                    || kind == StatusMessages.StatusKind.GROUP) {
                handleInboundMessage(node);
            } else {
                // Channel Status uses a different plaintext shape. Ack it so
                // it is not redelivered forever, then surface the raw stanza.
                c.retryOps.sendAck(node);
                c.listener.onStanza(node);
            }
            return true;
        }

        if (!"iq".equals(node.tag())) return false;

        String type = node.attr("type");
        if ("result".equals(type) || "error".equals(type)) {
            String id = node.attr("id");
            var pending = id == null ? null : c.pendingIqResults.remove(id);
            if (pending != null) { pending.complete(node); return true; }
        }

        BinaryNode pairDevice  = node.child("pair-device");
        BinaryNode pairSuccess = node.child("pair-success");

        if (pairDevice != null) {
            List<String> qrs = pair.qrRefsFrom(pairDevice);
            c.messageOps.send(pair.ackPairDevice(node.attr("id")));
            JaWaClient.LOG.info("Got {} QR refs", qrs.size());
            c.listener.onQr(qrs);
            return true;
        }
        if (pairSuccess != null) {
            BinaryNode reply = pair.handlePairSuccess(node);
            c.messageOps.send(reply);
            if (c.creds.meLid != null && c.creds.meJid != null) {
                c.identityOps.learnLidMapping(c.creds.meLid, c.creds.meJid, LidMapping.Source.SELF);
            }
            c.store.save(c.creds);
            c.listener.onPaired(c.creds.meJid, c.creds.pushName, c.creds.platform);

            c.reconnectAfterPair.set(true);
            return true;
        }

        if ("get".equals(node.attr("type"))
                && "urn:xmpp:ping".equals(node.attr("xmlns"))) {
            String pid = node.attr("id");
            if (pid != null) {
                c.messageOps.send(new BinaryNode("iq",
                    Map.of("to", Jid.SERVER_WHATSAPP,
                                     "type", "result",
                                     "id", pid),
                    null));
            } else {
                JaWaClient.LOG.warn("Ping IQ has no id; cannot ack: {}", node);
            }
            return true;
        }
        return false;
    }

    void dispatchMessageUpdate(MessageReceiver.Decoded decoded) {
        TypedEvents.MessageUpdateEvent event = TypedEvents.messageUpdate(decoded);
        if (event == null) return;
        try { c.listener.onMessageUpdate(event); }
        catch (Throwable t) { JaWaClient.LOG.warn("listener.onMessageUpdate threw", t); }
    }

    void handleInboundMessage(BinaryNode message) {
        BotMessages.MsmsgStanza msmsg = BotMessages.parseMsmsg(message);
        if (msmsg != null) {
            c.interactiveOps.handleBotChunk(message, msmsg, false);
            return;
        }
        Optional<RetryManager.UnavailableKind> unavailable =
            RetryManager.classifyUnavailable(message);
        if (unavailable.isPresent()) {
            handleUnavailableMessage(message, unavailable.get());
            return;
        }
        try {
            MessageReceiver.Decoded decoded =
                MessageReceiver.decode(message, c.protocolStore, c.senderKeyStore,
                    new MessageReceiver.PqContext(c.creds, c.kyberPreKeyStore));
            processDecoded(message, decoded, true);
        } catch (MessageReceiver.DecryptException de) {
            JaWaClient.LOG.warn("Decrypt failed for message id={} from={}: {}",
                message.attr("id"), message.attr("from"), de.getMessage());
            c.retryOps.sendAck(message);
            if (de.senderKeyMissing()) {
                c.pendingSenderKeyMessages.put(message);
            }
            String chatJid = ProfileOps.inboundChatJid(message);
            String senderJid = inboundSenderJid(message);
            long timestamp = parseTimestamp(message);
            try {
                c.listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, senderJid, message.attr("id"), timestamp, false,
                    null, de.senderKeyMissing(), de.getMessage()));
            } catch (Throwable t) {
                JaWaClient.LOG.warn("listener.onUndecryptable threw", t);
            }
            c.retryOps.sendRetryReceipt(message, de.senderKeyMissing());
            c.retryOps.schedulePlaceholderResend(chatJid, senderJid, message.attr("id"),
                timestamp, c.identityOps.isOwnSender(senderJid));
        }
    }

    static String inboundSenderJid(BinaryNode message) {
        String participant = message.attr("participant");
        return participant != null ? participant : message.attr("from");
    }

    static long parseTimestamp(BinaryNode message) {
        String t = message.attr("t");
        if (t == null) return 0L;
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    void handleUnavailableMessage(BinaryNode message,
                                          RetryManager.UnavailableKind kind) {
        c.retryOps.sendAck(message);
        String chatJid = ProfileOps.inboundChatJid(message);
        String senderJid = inboundSenderJid(message);
        String msgId = message.attr("id");
        long timestamp = parseTimestamp(message);
        boolean resendRequested = kind.recoverable()
            && c.retryOps.requestPlaceholderResend(chatJid, senderJid, msgId, timestamp,
                c.identityOps.isOwnSender(senderJid));
        JaWaClient.LOG.info("Unavailable message id={} chat={} kind={} resendRequested={}",
            msgId, chatJid, kind, resendRequested);
        try {
            c.listener.onUnavailable(new RetryManager.UnavailableMessage(
                chatJid, senderJid, msgId, timestamp, kind, resendRequested));
            c.listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                chatJid, senderJid, msgId, timestamp, true, kind, false,
                "unavailable placeholder"));
        } catch (Throwable t) {
            JaWaClient.LOG.warn("listener unavailable callback threw", t);
        }
    }

    void processDecoded(BinaryNode message,
                                MessageReceiver.Decoded decoded,
                                boolean ackAndReceipt) {
        if (decoded.msgId() != null) {
            c.retryOps.cancelPlaceholderResend(decoded.msgId());
            c.pendingSenderKeyMessages.remove(decoded.msgId());
        }
        if (decoded.message() != null
                && decoded.message().hasConditionalRevealMessage()) {
            var scheduled = decoded.message().getConditionalRevealMessage();
            String revealKeyId = scheduled.hasRevealKeyId()
                ? scheduled.getRevealKeyId() : null;
            ScheduledMessages.Meta meta = ScheduledMessages.parseMeta(message);
            if (revealKeyId != null && !revealKeyId.isBlank()) {
                byte[] orphanKey = c.orphanRevealKeys.remove(revealKeyId);
                if (orphanKey != null && !c.identityOps.isOwnSender(decoded.senderJid())) {
                    try {
                        decoded = c.retryOps.revealScheduled(decoded, orphanKey,
                            meta != null ? meta.scheduledTimestamp() : 0);
                    } catch (Throwable t) {
                        JaWaClient.LOG.warn("Failed to decrypt scheduled message {}",
                            revealKeyId, t);
                        return;
                    }
                } else {
                    c.pendingScheduled.put(revealKeyId, new JaWaClient.PendingScheduled(
                        message, decoded,
                        meta != null ? meta.scheduledTimestamp() : 0,
                        meta != null ? meta.revealKey() : null));
                    if (ackAndReceipt) {
                        c.retryOps.sendAck(message);
                        c.retryOps.sendDeliveryReceipt(message);
                    }
                    return;
                }
            }
        }
        if (decoded.encType() != null && decoded.message() != null) {
            c.identityOps.learnIdentityPair(message.attr("from"), message.attr("sender_pn"),
                LidMapping.Source.AUTHENTICATED_MESSAGE);
            c.identityOps.learnIdentityPair(message.attr("participant"),
                message.attr("participant_pn"),
                LidMapping.Source.AUTHENTICATED_MESSAGE);
        }
        if (decoded.message() != null) {
            if (decoded.message().hasProtocolMessage()) {
                var proto = decoded.message().getProtocolMessage();
                if (proto.getType() == Wa.Message.ProtocolMessage.Type.EPHEMERAL_SETTING) {
                    String chat = decoded.chatJid();
                    int exp = proto.getEphemeralExpiration();
                    if (chat != null) {
                        c.profileOps.setChatEphemeralTimer(chat, exp);
                    }
                }
            } else {
                int exp = extractExpiration(decoded.message());
                if (exp > 0) {
                    String chat = decoded.chatJid();
                    if (chat != null) {
                        c.profileOps.setChatEphemeralTimer(chat, exp);
                    }
                }
            }
        }
        if (decoded.message() != null && decoded.msgId() != null) {
            String chatJid = decoded.chatJid();
            long ts = decoded.timestamp() > 0 ? decoded.timestamp()
                : System.currentTimeMillis() / 1000L;
            if (c.identityOps.isOwnSender(decoded.senderJid())) {
                c.messageSecrets.captureOwn(chatJid, c.identityOps.ownJids(),
                    decoded.msgId(), decoded.message(), ts);
            } else {
                c.messageSecrets.capture(chatJid, decoded.senderJid(),
                    decoded.msgId(), decoded.message(), ts);
            }
            Wa.Message inner = MessageSecretManager.unwrap(decoded.message());
            if (inner != null && inner.hasProtocolMessage()
                    && inner.getProtocolMessage().getType()
                        == Wa.Message.ProtocolMessage.Type.REVOKE
                    && inner.getProtocolMessage().hasKey()) {
                c.messageSecrets.deleteMessage(chatJid,
                    inner.getProtocolMessage().getKey().getId());
                c.sentMessageCache.remove(chatJid,
                    inner.getProtocolMessage().getKey().getId());
            }
            Optional<DecryptedAddon> addon = c.messageSecrets.decryptAddon(
                chatJid, decoded.senderJid(), c.identityOps.ownJids(), decoded.message());
            if (addon.isPresent()) {
                decoded = decoded.withAddon(addon.get());
                if (addon.get().message() != null) {
                    c.messageSecrets.capture(chatJid, decoded.senderJid(),
                        decoded.msgId(), addon.get().message(), ts);
                }
            }
        }
        if (c.identityOps.isOwnSender(decoded.senderJid())) {
            c.retryOps.captureAppStateKeysFrom(decoded);
            c.interactiveOps.learnBotThreadFrom(decoded);
        }
        c.interactiveOps.replayPendingBotChunks(decoded.msgId());
        if (ackAndReceipt) {
            c.retryOps.sendAck(message);
            c.retryOps.sendDeliveryReceipt(message);
        }

        if (c.retryOps.handleHistorySyncNotification(decoded)) {
            return;
        }
        if (c.retryOps.handlePlaceholderResponse(decoded)) {
            return;
        }

        if (c.autoIgnoreOfflineMessages && decoded.timestamp() > 0 && c.connectedAtEpochSec > 0
                && decoded.timestamp() < (c.connectedAtEpochSec - c.offlineMessageGracePeriodSec)) {
            JaWaClient.LOG.info("Ignored offline message id={} (sent at {}, connected at {})",
                decoded.msgId(), decoded.timestamp(), c.connectedAtEpochSec);
            c.retryOps.retryPendingSenderKeyMessages(decoded);
            return;
        }

        try { c.listener.onMessage(decoded); }
        catch (Throwable t) { JaWaClient.LOG.warn("listener.onMessage threw", t); }
        dispatchMessageUpdate(decoded);
        c.retryOps.retryPendingSenderKeyMessages(decoded);
    }

    static int extractExpiration(Wa.Message msg) {
        if (msg == null) return 0;
        if (msg.hasExtendedTextMessage() && msg.getExtendedTextMessage().hasContextInfo()) {
            return msg.getExtendedTextMessage().getContextInfo().getExpiration();
        }
        if (msg.hasImageMessage() && msg.getImageMessage().hasContextInfo()) {
            return msg.getImageMessage().getContextInfo().getExpiration();
        }
        if (msg.hasVideoMessage() && msg.getVideoMessage().hasContextInfo()) {
            return msg.getVideoMessage().getContextInfo().getExpiration();
        }
        if (msg.hasDocumentMessage() && msg.getDocumentMessage().hasContextInfo()) {
            return msg.getDocumentMessage().getContextInfo().getExpiration();
        }
        if (msg.hasAudioMessage() && msg.getAudioMessage().hasContextInfo()) {
            return msg.getAudioMessage().getContextInfo().getExpiration();
        }
        if (msg.hasStickerMessage() && msg.getStickerMessage().hasContextInfo()) {
            return msg.getStickerMessage().getContextInfo().getExpiration();
        }
        return 0;
    }
}
