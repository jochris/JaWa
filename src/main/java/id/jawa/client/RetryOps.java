package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.event.TypedEvents;
import id.jawa.feature.abprops.AbProps;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.appstate.AppStateKey;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.appstate.PatchName;
import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.MessageSender;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.messaging.SentMessageCache;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.feature.scheduled.ScheduledMessages;
import id.jawa.feature.status.StatusMessages;
import id.jawa.feature.signal.PreKeyBundleFetcher;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.ecc.ECKeyPair;
import org.whispersystems.libsignal.state.PreKeyRecord;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class RetryOps {

    private final JaWaClient c;

    RetryOps(JaWaClient c) {
        this.c = c;
    }

    static final long RETRY_COUNTER_TTL_MS = 3_600_000L;

    Object retryLock(String key) {
        return c.retryLocks[Math.floorMod(key.hashCode(), c.retryLocks.length)];
    }

    void pruneRetryCounters(java.util.concurrent.ConcurrentMap<String, JaWaClient.RetryCounter> map,
                            long now) {
        if (map.size() <= 4096) return;
        map.entrySet().removeIf(e -> now - e.getValue().lastSeenMillis() > RETRY_COUNTER_TTL_MS);
    }

    void captureAppStateKeysFrom(MessageReceiver.Decoded decoded) {
        if (c.appStateKeyStorage == null || decoded.message() == null) return;
        if (!decoded.message().hasProtocolMessage()) return;
        var pm = decoded.message().getProtocolMessage();
        if (!pm.hasAppStateSyncKeyShare()) return;
        int count = 0;
        for (Wa.Message.AppStateSyncKey k : pm.getAppStateSyncKeyShare().getKeysList()) {
            byte[] id = k.getKeyId().getKeyId().toByteArray();
            byte[] data = k.getKeyData().getKeyData().toByteArray();
            if (data.length != 32) continue;
            long ts = k.getKeyData().getTimestamp();
            c.appStateKeyStorage.put(new AppStateKey(id, data), ts > 0 ? ts : System.currentTimeMillis());
            count++;
        }
        if (count > 0) {
            JaWaClient.LOG.info("Persisted {} app-state key(s) shared by {}", count, decoded.senderJid());
            try { c.listener.onAppStateKeysReceived(count); }
            catch (Throwable t) { JaWaClient.LOG.warn("listener.onAppStateKeysReceived threw", t); }
        }
    }

    /**
     * Syncs one app-state collection with full MAC validation (mutation,
     * patch, and snapshot MACs plus the LtHash transition) into the persisted
     * collection state. {@code fromVersion} is kept for compatibility; the
     * stored state version decides where sync resumes.
     */
    public CompletableFuture<List<AppStateProcessor.Mutation>>
            requestAppStateSync(PatchName name, long fromVersion) {
        if (c.appStateManager == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("signalDir not set: app-state sync requires persistent storage"));
        }
        return c.appStateManager.sync(name).thenApply(all -> {
            if (name == PatchName.REGULAR) c.businessAgents.applyAll(all);
            JaWaClient.LOG.info("App-state sync {}: {} mutation(s) decoded and MAC-validated",
                name.wire, all.size());
            if (!all.isEmpty()) {
                try { c.listener.onAppStateMutations(name, all); }
                catch (Throwable t) { JaWaClient.LOG.warn("listener.onAppStateMutations threw", t); }
                for (AppStateProcessor.Mutation mutation : all) {
                    c.interactiveOps.dispatchTypedEvents(TypedEvents.appStateEvents(mutation));
                }
            }
            return all;
        });
    }

    public CompletableFuture<AbProps.Snapshot> fetchAbProps() {
        String hash = c.abPropsCache.seeded() ? c.abPropsCache.hash() : null;
        return c.connectionOps.sendIqAsync(AbProps.buildQuery(c.connectionOps.newIqId(), hash, c.abPropsCache.refreshId()))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("ab props sync rejected: " + resp);
                }
                AbProps.Snapshot parsed = AbProps.parseResponse(resp);
                if (parsed == null) {
                    throw new IllegalStateException("ab props response missing props node");
                }
                AbProps.Snapshot applied = c.abPropsCache.apply(parsed);
                JaWaClient.LOG.info("AB props sync: {} prop(s), delta={}, hash={}",
                    applied.props().size(), parsed.delta(), applied.hash());
                try { c.listener.onAbProps(applied); }
                catch (Throwable t) { JaWaClient.LOG.warn("listener.onAbProps threw", t); }
                return applied;
            });
    }

    public AbProps.Snapshot abProps() {
        return c.abPropsCache.snapshot();
    }

    public boolean abPropBool(int code, boolean fallback) {
        return c.abPropsCache.bool(code, fallback);
    }

    public int abPropInt(int code, int fallback) {
        return c.abPropsCache.integer(code, fallback);
    }

    public String abPropValue(int code) {
        return c.abPropsCache.value(code);
    }

    /** Writes one app-state mutation patch (syncs first, retries once on conflict). */
    public CompletableFuture<BinaryNode> writeAppState(AppStateActions.Pending pending) {
        if (c.appStateManager == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("signalDir not set: app-state write requires persistent storage"));
        }
        return c.appStateManager.write(List.of(pending));
    }

    MessageReceiver.Decoded revealScheduled(
            MessageReceiver.Decoded decoded, byte[] revealKey,
            long scheduledTimestamp) {
        Wa.Message outer = decoded.message();
        byte[] outerSecret = outer.hasMessageContextInfo()
                && outer.getMessageContextInfo().hasMessageSecret()
            ? outer.getMessageContextInfo().getMessageSecret().toByteArray()
            : null;
        Wa.Message inner = ScheduledMessages.decrypt(
            outer.getConditionalRevealMessage(), revealKey, outerSecret);
        String text = RichMessage.plainText(inner);
        long timestamp = scheduledTimestamp > 0 ? scheduledTimestamp
            : decoded.timestamp();
        return decoded.withMessage(inner,
            text != null ? text : decoded.text(), timestamp);
    }

    void handleScheduledNotification(String opName, String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> data = root == null ? null
            : NewsletterMex.map(root.get("data"));
        if (data == null) data = root;
        if (data == null) return;
        if ("NotificationScheduledMessageReveal".equals(opName)) {
            Map<String, Object> payload = NewsletterMex.map(
                data.get("xwa2_notify_scheduled_message_reveal"));
            if (payload == null) return;
            String revealKeyId = NewsletterMex.str(payload.get("rkid"));
            byte[] revealKey = ScheduledMessages.decodeRevealKey(
                NewsletterMex.str(payload.get("rk")));
            if (revealKeyId == null || revealKey == null) return;
            JaWaClient.PendingScheduled pending = c.pendingScheduled.remove(revealKeyId);
            if (pending == null) {
                c.orphanRevealKeys.put(revealKeyId, revealKey);
                return;
            }
            if (pending.revealKey() != null) {
                c.pendingScheduled.put(revealKeyId, pending);
                return;
            }
            long timestamp = NewsletterMex.num(payload.get("st"));
            try {
                MessageReceiver.Decoded revealed = revealScheduled(
                    pending.decoded(), revealKey,
                    timestamp > 0 ? timestamp : pending.scheduledTimestamp());
                c.receiveOps.processDecoded(pending.stanza(), revealed, false);
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to decrypt scheduled message {}", revealKeyId, t);
            }
        } else if ("NotificationScheduledMessagePost".equals(opName)) {
            Map<String, Object> payload = NewsletterMex.map(
                data.get("xwa2_notify_scheduled_message_post"));
            if (payload == null) return;
            String revealKeyId = NewsletterMex.str(payload.get("rkid"));
            String status = NewsletterMex.str(payload.get("status"));
            if (revealKeyId == null || status == null) return;
            JaWaClient.PendingScheduled pending = c.pendingScheduled.remove(revealKeyId);
            if (pending == null) return;
            c.scheduledRevealKeyIds.values().remove(revealKeyId);
            if (!"SUCCESS".equals(status) || pending.revealKey() == null) {
                if (!"SUCCESS".equals(status)) {
                    JaWaClient.LOG.warn("Scheduled message {} failed to post: {}",
                        revealKeyId, status);
                }
                return;
            }
            try {
                MessageReceiver.Decoded revealed = revealScheduled(
                    pending.decoded(), pending.revealKey(),
                    pending.scheduledTimestamp());
                c.receiveOps.processDecoded(pending.stanza(), revealed, false);
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to decrypt scheduled message {}", revealKeyId, t);
            }
        }
    }

    /**
     * Dispatches messages recovered from the primary phone. Placeholder
     * responses are self-only protocol messages: a response from anyone
     * else is dropped, never surfaced as a forged message.
     *
     * @return true when the decoded message was a placeholder response
     */
    boolean handlePlaceholderResponse(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null || !decoded.message().hasProtocolMessage()) {
            return false;
        }
        var protocol = decoded.message().getProtocolMessage();
        if (protocol.getType()
                != Wa.Message.ProtocolMessage.Type.PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE) {
            return false;
        }
        if (!c.identityOps.isOwnSender(decoded.senderJid())) {
            JaWaClient.LOG.warn("Dropping placeholder resend response from non-own sender {}",
                decoded.senderJid());
            return true;
        }
        for (HistorySyncManager.RequestResponse response
                : HistorySyncManager.parseRequestResponses(decoded.message())) {
            try { c.listener.onHistorySyncRequestResponse(response); }
            catch (Throwable t) {
                JaWaClient.LOG.warn("listener.onHistorySyncRequestResponse threw", t);
            }
        }
        List<MessageReceiver.Decoded> recovered =
            RetryManager.parsePlaceholderResponse(decoded.message(), decoded.msgId());
        for (MessageReceiver.Decoded entry : recovered) {
            cancelPlaceholderResend(entry.msgId());
            c.pendingSenderKeyMessages.remove(entry.msgId());
            long ts = entry.timestamp() > 0 ? entry.timestamp()
                : System.currentTimeMillis() / 1000L;
            if (c.identityOps.isOwnSender(entry.senderJid())) {
                c.messageSecrets.captureOwn(entry.chatJid(), c.identityOps.ownJids(),
                    entry.msgId(), entry.message(), ts);
            } else {
                c.messageSecrets.capture(entry.chatJid(), entry.senderJid(),
                    entry.msgId(), entry.message(), ts);
            }
            Optional<DecryptedAddon> addon = c.messageSecrets.decryptAddon(
                entry.chatJid(), entry.senderJid(), c.identityOps.ownJids(), entry.message());
            MessageReceiver.Decoded dispatch = addon.isPresent()
                ? entry.withAddon(addon.get()) : entry;
            JaWaClient.LOG.info("Recovered unavailable message id={} chat={} via placeholder resend",
                dispatch.msgId(), dispatch.chatJid());
            try { c.listener.onMessage(dispatch); }
            catch (Throwable t) { JaWaClient.LOG.warn("listener.onMessage threw", t); }
            c.receiveOps.dispatchMessageUpdate(dispatch);
        }
        return true;
    }

    /**
     * After a sender-key distribution message lands, group stanzas that
     * failed only for a missing sender key are decrypted again locally.
     */
    void retryPendingSenderKeyMessages(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null
                || !decoded.message().hasSenderKeyDistributionMessage()) {
            return;
        }
        var skdm = decoded.message().getSenderKeyDistributionMessage();
        String groupJid = skdm.getGroupId();
        if (groupJid == null || groupJid.isBlank()) return;
        List<RetryManager.PendingSenderKeyMessages.Pending> pending =
            c.pendingSenderKeyMessages.drain(groupJid, decoded.senderJid());
        for (var entry : pending) {
            try {
                MessageReceiver.Decoded recovered = MessageReceiver.decode(
                    entry.stanza(), c.protocolStore, c.senderKeyStore,
                    new MessageReceiver.PqContext(c.creds, c.kyberPreKeyStore));
                JaWaClient.LOG.info("Recovered pending sender-key message id={} group={}",
                    entry.msgId(), groupJid);
                sendDeliveryReceipt(entry.stanza());
                c.receiveOps.processDecoded(entry.stanza(), recovered, false);
            } catch (MessageReceiver.DecryptException de) {
                JaWaClient.LOG.debug("Pending sender-key message id={} still undecryptable: {}",
                    entry.msgId(), de.getMessage());
            }
        }
    }

    void sendAck(BinaryNode original) {
        String id = original.attr("id");
        String from = original.attr("from");
        if (id == null || from == null) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("class", original.tag());
        attrs.put("id", id);
        attrs.put("to", from);
        String participant = original.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = original.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);

        if (!"message".equals(original.tag())) {
            String type = original.attr("type");
            if (type != null) attrs.put("type", type);
        }
        c.messageOps.send(new BinaryNode("ack", attrs, null));
    }

    void sendDeliveryReceipt(BinaryNode message) {
        sendReceipt(message, null);
    }

    void sendRetryReceipt(BinaryNode message) {
        sendRetryReceipt(message, false);
    }

    /**
     * Asks the sender to resend an undecryptable message. From the second
     * attempt (or immediately when a group sender key is missing) the
     * receipt carries a fresh one-time pre-key bundle so the sender can
     * rebuild the Signal session instead of re-encrypting on a broken one.
     */
    void sendRetryReceipt(BinaryNode message, boolean forceIncludeKeys) {
        String id = message.attr("id");
        String from = message.attr("from");
        if (id == null || from == null || c.creds == null) return;

        BinaryNode enc = message.child("enc");
        int countInMessage = enc == null ? 0
            : RetryManager.parseInt(enc.attr("count"), 0);
        String retryKey = from + "\n" + message.attr("participant", "") + "\n" + id;
        long now = System.currentTimeMillis();
        pruneRetryCounters(c.messageRetries, now);
        int[] retryCountBox = new int[1];
        c.messageRetries.compute(retryKey, (key, old) -> {
            int base = old == null || now - old.lastSeenMillis() > RETRY_COUNTER_TTL_MS
                ? Math.max(0, countInMessage) : old.count();
            int next = Math.min(JaWaClient.MAX_RETRY_COUNT + 1, base + 1);
            retryCountBox[0] = next;
            return new JaWaClient.RetryCounter(next, next, now);
        });
        int retryCount = retryCountBox[0];
        if (retryCount > JaWaClient.MAX_RETRY_COUNT) {
            JaWaClient.LOG.warn("Giving up retry-receipt for id={} (count={} > {})", id, retryCount, JaWaClient.MAX_RETRY_COUNT);
            return;
        }

        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", id);
        attrs.put("to", from);
        attrs.put("type", "retry");
        String participant = message.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = message.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);

        BinaryNode retry = new BinaryNode("retry", Map.of(
            "count", Integer.toString(retryCount),
            "id",    id,
            "t",     message.attr("t", "0"),
            "v",     "1"
        ), null);
        BinaryNode registration = new BinaryNode("registration", Map.of(),
            OutboundOps.encodeUintBE(c.creds.registrationId, 4));

        List<BinaryNode> content = new ArrayList<>(List.of(retry, registration));
        if (retryCount > 1 || forceIncludeKeys) {
            BinaryNode keys = buildRetryKeysNode();
            if (keys != null) content.add(keys);
        }
        c.messageOps.send(new BinaryNode("receipt", attrs, content));
        JaWaClient.LOG.debug("Sent retry receipt id={} count={} keys={}", id, retryCount,
            content.size() > 2);
    }

    BinaryNode buildRetryKeysNode() {
        try {
            int preKeyId = c.creds.nextPreKeyId++;
            KeyPair25519 preKey = Curve25519.generateKeyPair();
            c.signalStore.putPreKey(preKeyId, preKey);
            if (c.protocolStore != null) {
                byte[] prefixedPub = Curve25519.prependType(preKey.publicKey());
                ECKeyPair kp = new ECKeyPair(
                    Curve.decodePoint(prefixedPub, 0),
                    Curve.decodePrivatePoint(preKey.privateKey()));
                c.protocolStore.storePreKey(preKeyId, new PreKeyRecord(preKeyId, kp));
            }
            if (c.creds.firstUnuploadedPreKeyId < c.creds.nextPreKeyId) {
                c.creds.firstUnuploadedPreKeyId = c.creds.nextPreKeyId;
            }
            try { c.store.save(c.creds); } catch (Exception e) {
                JaWaClient.LOG.debug("save creds after retry pre-key failed", e);
            }
            List<BinaryNode> keys = new ArrayList<>(List.of(
                new BinaryNode("type", Map.of(),
                    new byte[] { Curve25519.KEY_BUNDLE_TYPE }),
                new BinaryNode("identity", Map.of(),
                    c.creds.signedIdentityKey.publicKey()),
                new BinaryNode("key", Map.of(), List.of(
                    new BinaryNode("id", Map.of(), OutboundOps.encodeUintBE(preKeyId, 3)),
                    new BinaryNode("value", Map.of(), preKey.publicKey()))),
                new BinaryNode("skey", Map.of(), List.of(
                    new BinaryNode("id", Map.of(),
                        OutboundOps.encodeUintBE(c.creds.signedPreKey.keyId(), 3)),
                    new BinaryNode("value", Map.of(),
                        c.creds.signedPreKey.keyPair().publicKey()),
                    new BinaryNode("signature", Map.of(),
                        c.creds.signedPreKey.signature())))
            ));
            if (c.kyberPreKeyStore != null) {
                var kyber = c.kyberPreKeyStore.latestLastResort();
                if (kyber != null) {
                    keys.add(new BinaryNode("pqkey", Map.of(), List.of(
                        new BinaryNode("id", Map.of(), OutboundOps.encodeUintBE(kyber.keyId(), 3)),
                        new BinaryNode("value", Map.of(), kyber.publicKey()),
                        new BinaryNode("signature", Map.of(), kyber.signature()))));
                }
            }
            if (c.creds.account != null) {
                keys.add(new BinaryNode("device-identity", Map.of(), c.creds.account));
            }
            return new BinaryNode("keys", Map.of(), keys);
        } catch (Exception e) {
            JaWaClient.LOG.warn("Failed to build retry keys bundle", e);
            return null;
        }
    }

    ScheduledExecutorService retryScheduler() {
        ScheduledExecutorService scheduler = c.retryScheduler;
        if (scheduler == null) {
            synchronized (c) {
                scheduler = c.retryScheduler;
                if (scheduler == null) {
                    scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = Thread.ofVirtual().name("jawa-retry").unstarted(r);
                        t.setDaemon(true);
                        return t;
                    });
                    c.retryScheduler = scheduler;
                }
            }
        }
        return scheduler;
    }

    void cancelPlaceholderResend(String msgId) {
        if (msgId == null) return;
        var scheduled = c.placeholderScheduled.remove(msgId);
        if (scheduled != null) scheduled.cancel(false);
        c.placeholderRequestsInFlight.removeIf(key -> key.endsWith("\n" + msgId));
    }

    void schedulePlaceholderResend(String chatJid, String senderJid,
                                           String msgId, long timestamp,
                                           boolean fromMe) {
        if (!c.autoPlaceholderResend || msgId == null
                || c.placeholderScheduled.containsKey(msgId)) {
            return;
        }
        long delay = c.placeholderResendDelaySeconds;
        if (delay <= 0) {
            requestPlaceholderResend(chatJid, senderJid, msgId, timestamp, fromMe);
            return;
        }
        var future = retryScheduler().schedule(() -> {
            c.placeholderScheduled.remove(msgId);
            requestPlaceholderResend(chatJid, senderJid, msgId, timestamp, fromMe);
        }, delay, TimeUnit.SECONDS);
        c.placeholderScheduled.put(msgId, future);
    }

    /**
     * Asks the primary phone to resend a message this device could not
     * read. Returns false when placeholder resend is disabled, the message
     * is older than the configured age window, or a request for it is
     * already in flight.
     */
    public boolean requestPlaceholderResend(String chatJid, String senderJid,
                                            String msgId, long timestampSeconds,
                                            boolean fromMe) {
        if (!c.autoPlaceholderResend || chatJid == null || msgId == null
                || c.creds == null || c.creds.meJid == null) {
            return false;
        }
        if (timestampSeconds > 0 && c.placeholderResendMaxAgeDays > 0) {
            long ageSeconds = System.currentTimeMillis() / 1000L - timestampSeconds;
            if (ageSeconds > c.placeholderResendMaxAgeDays * 86_400L) {
                JaWaClient.LOG.debug("Skipping placeholder resend for old message id={} age={}s",
                    msgId, ageSeconds);
                return false;
            }
        }
        String key = chatJid + "\n" + msgId;
        if (!c.placeholderRequestsInFlight.add(key)) return false;
        Wa.Message request = RetryManager.buildPlaceholderResendRequest(
            chatJid, senderJid, msgId, fromMe);
        sendPeerMessage(request).whenComplete((requestId, err) -> {
            if (err != null) {
                c.placeholderRequestsInFlight.remove(key);
                JaWaClient.LOG.warn("Placeholder resend request failed id={}: {}",
                    msgId, err.toString());
            } else {
                JaWaClient.LOG.debug("Requested placeholder resend id={} chat={} requestId={}",
                    msgId, chatJid, requestId);
                retryScheduler().schedule(
                    () -> c.placeholderRequestsInFlight.remove(key),
                    10, TimeUnit.MINUTES);
            }
        });
        return true;
    }

    /**
     * Sends a peer protocol message to the account's primary device.
     *
     * @return future resolving to the peer message id
     */
    public CompletableFuture<String> sendPeerMessage(Wa.Message msg) {
        if (c.creds == null || c.creds.meJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        String ownBare = IdentityManager.bare(c.creds.meJid);
        String encryptionJid = c.creds.meLid != null && !c.creds.meLid.isBlank()
            ? IdentityManager.bare(c.creds.meLid) : ownBare;
        return c.identityOps.fetchBundlesAndInstallSessions(List.of(encryptionJid))
            .thenApply(addresses -> {
                String msgId = c.connectionOps.generateMessageId();
                c.messageSendLock.lock();
                try {
                    MessageSender.Result result = MessageSender.buildPeerStanza(
                        c.protocolStore, c.creds, msgId, ownBare, encryptionJid, msg);
                    c.messageOps.send(result.stanza());
                    return msgId;
                } finally {
                    c.messageSendLock.unlock();
                }
            });
    }

    /** Asks the primary phone to regenerate one failed history chunk. */
    public CompletableFuture<String> requestHistoryChunkRetry(
            Wa.Message.HistorySyncNotification notification,
            String chunkNotificationId) {
        return sendPeerMessage(HistorySyncManager.buildChunkRetryRequest(
            notification, chunkNotificationId));
    }

    /**
     * History notifications are self-only protocol messages. Automatic
     * download runs off the reader thread; duplicates of a chunk already
     * processed are dropped.
     *
     * @return true when the decoded message was a history notification
     */
    boolean handleHistorySyncNotification(
            MessageReceiver.Decoded decoded) {
        var notification = HistorySyncManager.notificationOf(decoded.message());
        if (notification.isEmpty()) return false;
        if (!c.identityOps.isOwnSender(decoded.senderJid())) {
            JaWaClient.LOG.warn("Dropping history sync notification from non-own sender {}",
                decoded.senderJid());
            return true;
        }
        if (!c.autoHistorySyncDownload) return false;
        Wa.Message.HistorySyncNotification notif = notification.get();
        String key = notif.getSyncType() + "\n" + notif.getChunkOrder()
            + "\n" + notif.getOriginalMessageId();
        if (c.historyChunksDone.contains(key)
                || !c.historyChunksInFlight.add(key)) {
            JaWaClient.LOG.debug("Skipping duplicate history chunk {}", key);
            return true;
        }
        c.mediaOps.downloadHistorySync(notif).whenComplete((chunk, err) -> {
            c.historyChunksInFlight.remove(key);
            if (err != null) {
                JaWaClient.LOG.warn("History sync chunk {} failed: {}", key,
                    err.toString());
                return;
            }
            if (c.historyChunksDone.size() > 512) c.historyChunksDone.clear();
            c.historyChunksDone.add(key);
            JaWaClient.LOG.info("History sync {} chunk {}: {} conversations, "
                    + "{} messages, extracted {} mappings, {} tctokens, "
                    + "{} secrets",
                notif.getSyncType(), notif.getChunkOrder(),
                chunk.conversations().size(), chunk.messages().size(),
                chunk.extraction().lidMappings(),
                chunk.extraction().privacyTokens(),
                chunk.extraction().messageSecrets());
            try { c.listener.onHistorySync(chunk); }
            catch (Throwable t) {
                JaWaClient.LOG.warn("listener.onHistorySync threw", t);
            }
            c.interactiveOps.dispatchTypedEvents(TypedEvents.historyEvents(chunk));
            if (!notif.getDirectPath().isBlank()) {
                c.mediaOps.deleteMedia(notif.getDirectPath(),
                    notif.getFileEncSha256().toByteArray(),
                    MediaCrypto.MediaType.HISTORY);
            }
        });
        return true;
    }

    /**
     * Answers retry receipts by re-encrypting the original message for the
     * single requesting device. Group resends embed a fresh sender-key
     * distribution message; own-device resends are wrapped as
     * device-sent messages. A fresh pre-key bundle in the receipt (or a
     * stale session at retry count two and above) rebuilds the session
     * before encrypting.
     */
    void handleRetryReceipt(BinaryNode receipt) {
        for (RetryManager.RetryRequest request
                : RetryManager.parseRetryReceipt(receipt, c.identityOps.ownJids())) {
            try {
                handleRetryRequest(receipt, request);
            } catch (RuntimeException e) {
                JaWaClient.LOG.warn("Retry resend failed for {} {}: {}",
                    request.requesterJid(), request.msgId(), e.toString());
            }
        }
    }

    void handleRetryRequest(BinaryNode receipt,
                                    RetryManager.RetryRequest request) {
        String counterKey = request.chatJid() + "\n" + request.requesterJid()
            + "\n" + request.msgId();
        synchronized (retryLock(counterKey)) {
            handleRetryRequestLocked(receipt, request, counterKey);
        }
    }

    void handleRetryRequestLocked(BinaryNode receipt,
                                    RetryManager.RetryRequest request,
                                    String counterKey) {
        long now = System.currentTimeMillis();
        pruneRetryCounters(c.incomingRetryCounters, now);
        JaWaClient.RetryCounter existing = c.incomingRetryCounters.get(counterKey);
        if (existing != null && now - existing.lastSeenMillis() <= RETRY_COUNTER_TTL_MS) {
            if (request.count() > 0 && request.count() <= existing.lastHandledCount()) {
                JaWaClient.LOG.debug("Dropping duplicate retry request from {} for {} count {}",
                    request.requesterJid(), request.msgId(), request.count());
                return;
            }
            if (existing.count() >= c.maxIncomingRetryRequests) {
                JaWaClient.LOG.warn("Dropping retry request from {} for {}: internal counter {}",
                    request.requesterJid(), request.msgId(), existing.count());
                return;
            }
        }
        Wa.Message original = c.sentMessageCache.get(request.chatJid(), request.msgId())
            .map(SentMessageCache.Entry::message)
            .orElse(null);
        if (original == null && c.messageRetryLookup != null) {
            try {
                original = c.messageRetryLookup.lookup(request.requesterJid(),
                    request.chatJid(), request.msgId());
            } catch (Throwable t) {
                JaWaClient.LOG.warn("messageRetryLookup threw for {}", request.msgId(), t);
            }
        }
        if (original == null) {
            JaWaClient.LOG.warn("Cannot answer retry receipt for {} in {}: message not in cache",
                request.msgId(), request.chatJid());
            return;
        }
        int base = existing == null || now - existing.lastSeenMillis() > RETRY_COUNTER_TTL_MS
            ? 0 : existing.count();
        c.incomingRetryCounters.put(counterKey, new JaWaClient.RetryCounter(
            Math.min(c.maxIncomingRetryRequests, base + 1),
            Math.max(request.count(), existing == null ? 0 : existing.lastHandledCount()),
            now));

        Wa.Message plaintext = original;
        if (request.group()) {
            boolean lidAddressing = request.requesterJid() != null
                && request.requesterJid().endsWith("@lid");
            plaintext = GroupSender.withFreshSenderKeyDistribution(
                c.senderKeyStore, c.creds, request.chatJid(), lidAddressing, original);
        } else if (request.fromMe()) {
            plaintext = MessageEncoder.deviceSent(request.chatJid(), original);
        }

        String encryptionJid = retryEncryptionJid(request);
        ensureRetrySession(receipt, request, encryptionJid);

        String toJid = request.group() ? request.chatJid() : request.requesterJid();
        String participant = request.group() ? request.requesterJid() : null;
        String recipient = request.recipientJid();
        if (recipient == null && request.fromMe() && !request.group()) {
            recipient = request.chatJid();
        }
        long timestamp = request.timestamp() > 0 ? request.timestamp()
            : c.sentMessageCache.get(request.chatJid(), request.msgId())
                .map(SentMessageCache.Entry::timestampSeconds).orElse(0L);
        c.messageSendLock.lock();
        try {
            MessageSender.Result result = MessageSender.buildRetryStanza(
                c.protocolStore, c.creds, request.msgId(), toJid,
                request.requesterJid(), encryptionJid, participant, recipient,
                request.count(), timestamp, plaintext);
            c.messageOps.send(result.stanza());
            JaWaClient.LOG.info("Resent message id={} chat={} to device {} (retry count {})",
                request.msgId(), request.chatJid(), request.requesterJid(),
                request.count());
        } finally {
            c.messageSendLock.unlock();
        }
    }

    String retryEncryptionJid(RetryManager.RetryRequest request) {
        String wire = request.requesterJid();
        if (wire == null || c.protocolStore == null) return wire;
        Jid wireJid = Jid.parse(wire);
        if (wireJid == null) return wire;
        if (c.protocolStore.containsSession(SessionBootstrap.addressFor(wireJid))) {
            return wire;
        }
        String alternateBare = IdentityManager.isLid(wire)
            ? c.identityManager.pnForLid(IdentityManager.bare(wire)).orElse(null)
            : c.identityManager.lidForPn(IdentityManager.bare(wire)).orElse(null);
        if (alternateBare == null) return wire;
        Jid alternate = Jid.parse(alternateBare);
        if (alternate == null) return wire;
        String alternateDevice = alternate.user()
            + (wireJid.device() != 0 ? ":" + wireJid.device() : "")
            + "@" + alternate.server();
        Jid alternateDeviceJid = Jid.parse(alternateDevice);
        return alternateDeviceJid != null
            && c.protocolStore.containsSession(
                SessionBootstrap.addressFor(alternateDeviceJid))
            ? alternateDevice : wire;
    }

    void ensureRetrySession(BinaryNode receipt,
                                    RetryManager.RetryRequest request,
                                    String encryptionJid) {
        if (c.protocolStore == null || encryptionJid == null) return;
        Jid encJid = Jid.parse(encryptionJid);
        if (encJid == null) return;
        SignalProtocolAddress addr = SessionBootstrap.addressFor(encJid);

        if (request.hasKeys()) {
            try {
                var bundle = PreKeyBundleFetcher.parseRetryBundle(
                    receipt, encryptionJid);
                if (bundle != null) {
                    c.protocolStore.deleteSession(addr);
                    SessionBootstrap.installAll(c.protocolStore, c.creds, List.of(bundle));
                    c.sessionRecreateHistory.put(encryptionJid,
                        System.currentTimeMillis());
                    JaWaClient.LOG.debug("Rebuilt session for {} from retry receipt keys",
                        encryptionJid);
                    return;
                }
            } catch (Throwable t) {
                JaWaClient.LOG.warn("Failed to install retry bundle for {}: {}",
                    encryptionJid, t.toString());
            }
        }

        boolean missing = !c.protocolStore.containsSession(addr);
        long lastRecreate = c.sessionRecreateHistory.getOrDefault(encryptionJid, 0L);
        boolean stale = request.count() >= 2
            && System.currentTimeMillis() - lastRecreate > 3_600_000L;
        if (!missing && !stale) return;
        c.sessionRecreateHistory.put(encryptionJid, System.currentTimeMillis());
        try {
            if (stale) c.protocolStore.deleteSession(addr);
            c.identityOps.fetchBundlesAndInstallSessions(List.of(encryptionJid))
                .get(30, TimeUnit.SECONDS);
            JaWaClient.LOG.debug("Recreated session for {} before retry resend ({})",
                encryptionJid, missing ? "missing" : "stale");
        } catch (Exception e) {
            JaWaClient.LOG.warn("Failed to recreate session for {}: {}",
                encryptionJid, e.toString());
        }
    }

    public void sendReadReceipt(String chatJid, String msgId, String senderJid) {
        sendStateReceipt(chatJid, msgId, senderJid, "read");
    }

    public void sendReadReceipt(MessageReceiver.Decoded target) {
        String chatJid = target.chatJid();
        String senderJid = target.groupJid() != null || target.isPersonalStatus()
            ? target.senderJid() : null;
        if (target.isStatus()) {
            c.profileOps.sendStatusReceipt(chatJid, target.msgId(), senderJid, "read");
        } else {
            sendReadReceipt(chatJid, target.msgId(), senderJid);
        }
    }

    public void sendPlayedReceipt(String chatJid, String msgId, String senderJid) {
        sendStateReceipt(chatJid, msgId, senderJid, "played");
    }

    public void sendPlayedReceipt(MessageReceiver.Decoded target) {
        String chatJid = target.chatJid();
        String senderJid = target.groupJid() != null ? target.senderJid() : null;
        sendPlayedReceipt(chatJid, target.msgId(), senderJid);
    }

    public void sendReadReceiptBatch(String chatJid, List<String> msgIds, String senderJid) {
        sendStateReceiptBatch(chatJid, msgIds, senderJid, "read");
    }

    public void sendReadSelfReceipt(String chatJid, String msgId) {
        sendStateReceipt(chatJid, msgId, null, "read-self");
    }

    public void sendPlayedSelfReceipt(String chatJid, String msgId) {
        sendStateReceipt(chatJid, msgId, null, "played-self");
    }

    void sendStateReceipt(String chatJid, String msgId, String senderJid, String type) {
        sendStateReceiptBatch(chatJid, List.of(msgId), senderJid, type);
    }

    void sendStateReceiptBatch(String chatJid, List<String> msgIds,
                                       String senderJid, String type) {
        if (msgIds.isEmpty()) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", msgIds.get(0));
        attrs.put("type", type);
        attrs.put("to", chatJid);
        attrs.put("t", Long.toString(System.currentTimeMillis() / 1000));
        if (senderJid != null && !senderJid.isBlank()
                && (chatJid.endsWith("@g.us")
                    || StatusMessages.STATUS_BROADCAST_JID.equals(chatJid))) {
            attrs.put("participant", senderJid);
        }
        if (StatusMessages.STATUS_BROADCAST_JID.equals(chatJid)) {
            attrs.put("class", "status");
        }
        BinaryNode receipt;
        if (msgIds.size() == 1) {
            receipt = new BinaryNode("receipt", attrs, null);
        } else {
            List<BinaryNode> items = new ArrayList<>();
            for (int i = 1; i < msgIds.size(); i++) {
                items.add(BinaryNode.of("item", Map.of("id", msgIds.get(i))));
            }
            BinaryNode list = new BinaryNode("list", Map.of(), items);
            receipt = new BinaryNode("receipt", attrs, List.of(list));
        }
        c.messageOps.send(receipt);
    }

    void sendReceipt(BinaryNode message, String type) {
        String id = message.attr("id");
        String from = message.attr("from");
        if (id == null || from == null) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", id);
        attrs.put("to", from);
        if ("status".equals(message.tag())
                || StatusMessages.hasGroupStatusMeta(message)) {
            attrs.put("class", "status");
        }
        if (type != null) attrs.put("type", type);
        String participant = message.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = message.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);
        c.messageOps.send(new BinaryNode("receipt", attrs, null));
    }
}
