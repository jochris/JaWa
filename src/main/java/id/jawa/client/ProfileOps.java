package id.jawa.client;

import id.jawa.domain.model.ChatPresence;
import id.jawa.domain.model.ContactQrTarget;
import id.jawa.domain.model.ContactStatus;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.ProfilePictureInfo;
import id.jawa.domain.model.UserInfo;
import id.jawa.feature.abprops.AbProps;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.business.BusinessAgents;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.identity.PrivacyTokenStanzas;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.UsyncQuery;
import id.jawa.feature.status.StatusMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

final class ProfileOps {

    private final JaWaClient c;

    ProfileOps(JaWaClient c) {
        this.c = c;
    }

    /**
     * Returns a map of cached per-chat disappearing message timers.
     *
     * @return Map of chat JID to timer in seconds
     */
    public Map<String, Integer> getChatEphemeralTimers() {
        return c.chatEphemeralTimers;
    }

    /**
     * Sets or clears the local ephemeral message expiration timer for a chat.
     *
     * @param chatJid Target conversation JID
     * @param timerSeconds Expiration duration in seconds (0 to disable)
     */
    public void setChatEphemeralTimer(String chatJid, int timerSeconds) {
        if (chatJid == null) return;
        if (timerSeconds > 0) {
            c.chatEphemeralTimers.put(chatJid, timerSeconds);
        } else {
            c.chatEphemeralTimers.remove(chatJid);
        }
    }

    /**
     * Returns the configured ephemeral message expiration timer in seconds for a chat.
     *
     * @param chatJid Target conversation JID
     * @return Expiration seconds, or 0 if disabled
     */
    public int getChatEphemeralTimer(String chatJid) {
        if (chatJid == null) return 0;
        return c.chatEphemeralTimers.getOrDefault(chatJid, 0);
    }

    /**
     * Wraps a message payload into an ephemeral container if the conversation timer is active.
     *
     * @param chatJid Target conversation JID
     * @param msg Raw Protobuf message
     * @return Ephemeral-wrapped message, or original message if no timer is active
     */
    public Wa.Message wrapEphemeralIfNeeded(String chatJid, Wa.Message msg) {
        if (!c.autoEphemeral || msg == null || chatJid == null) {
            return msg;
        }
        if (msg.hasEphemeralMessage() || msg.hasProtocolMessage() || msg.hasReactionMessage()) {
            return msg;
        }
        String key = chatJid;
        Jid parsed = Jid.parse(chatJid);
        if (parsed != null && !chatJid.endsWith("@g.us")) {
            key = parsed.user() + "@" + parsed.server();
        }
        Integer timer = c.chatEphemeralTimers.get(key);
        if (timer == null && !key.equals(chatJid)) {
            timer = c.chatEphemeralTimers.get(chatJid);
        }
        if (timer != null && timer > 0) {
            return Wa.Message.newBuilder()
                .setEphemeralMessage(Wa.Message.FutureProofMessage.newBuilder()
                    .setMessage(msg))
                .build();
        }
        return msg;
    }

    void startKeepalive() {
        if (c.keepalive != null) return;
        c.keepalive = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = Thread.ofVirtual().name("jawa-keepalive").unstarted(r);
            t.setDaemon(true);
            return t;
        });

        Runnable tick = new Runnable() {
            @Override public void run() {
                if (c.closing.get() || c.frame == null || !c.frame.isOpen()) return;
                try {
                    String iqId = c.connectionOps.newIqId();
                    BinaryNode ping = new BinaryNode("iq",
                        Map.of(
                            "to",    Jid.SERVER_WHATSAPP,
                            "type",  "get",
                            "xmlns", "w:p",
                            "id",    iqId
                        ),
                        List.of(new BinaryNode("ping", Map.of(), null)));
                    c.connectionOps.sendIqAsync(ping)
                        .orTimeout(15, TimeUnit.SECONDS)
                        .whenComplete((resp, err) -> {
                            if (err != null && !c.closing.get() && c.frame != null) {
                                JaWaClient.LOG.warn("Keepalive failed, closing zombie connection: {}",
                                    err.toString());
                                c.frame.close();
                            }
                        });
                } catch (Throwable t) {
                    JaWaClient.LOG.warn("Keepalive send failed", t);
                }

                long delay = 20 + ThreadLocalRandom.current().nextInt(10);
                ScheduledExecutorService executor = c.keepalive;
                if (executor != null && !executor.isShutdown()) {
                    executor.schedule(this, delay, TimeUnit.SECONDS);
                }
            }
        };
        c.keepalive.schedule(tick, 20, TimeUnit.SECONDS);
    }

    public CompletableFuture<String> sendContact(
            String chatJid, String displayName, String vcard) {
        Wa.Message msg = MessageEncoder.contactMessage(displayName, vcard);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendContacts(
            String chatJid, String displayName,
            List<MessageEncoder.ContactCard> contacts) {
        try {
            return c.messageOps.sendMessage(chatJid,
                MessageEncoder.contactsArrayMessage(displayName, contacts));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendContacts(
            String chatJid, List<MessageEncoder.ContactCard> contacts) {
        return sendContacts(chatJid, null, contacts);
    }

    /**
     * Posts a text Status using the whitelist audience from the current
     * Status privacy setting. Contacts/blacklist modes need an explicit
     * audience overload because JaWa does not maintain a contacts database.
     */
    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType) {
        return c.privacyOps.sendStatusWithPrivacyAudience(
            MessageEncoder.statusTextMessage(text, backgroundArgb, fontType));
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            List<String> audienceJids) {
        return sendStatus(MessageEncoder.statusTextMessage(text, backgroundArgb, fontType),
            StatusMessages.StatusSendOptions.audience(audienceJids));
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            StatusMessages.StatusSendOptions options) {
        return sendStatus(MessageEncoder.statusTextMessage(text, backgroundArgb, fontType),
            options);
    }

    /**
     * Posts a personal Status to an explicit audience. Mention targets are
     * listed on the Status stanza and then notified with separate
     * statusMentionMessage/groupStatusMentionMessage messages.
     */
    public CompletableFuture<String> sendStatus(
            Wa.Message message, StatusMessages.StatusSendOptions options) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(options, "options");
        return sendPersonalStatus(message, options, Map.of()).thenCompose(statusId -> {
            CompletableFuture<Void> notices = CompletableFuture.completedFuture(null);
            for (String target : options.mentionJids()) {
                notices = notices.thenCompose(ignored ->
                    sendStatusMention(target, statusId).thenApply(id -> null));
            }
            return notices.thenApply(ignored -> statusId);
        });
    }

    public CompletableFuture<String> sendStatus(
            Wa.Message message, List<String> audienceJids,
            List<String> mentionJids) {
        return sendStatus(message,
            StatusMessages.StatusSendOptions.of(audienceJids, mentionJids));
    }

    /** Sends one Status mention notice to a contact or group. */
    public CompletableFuture<String> sendStatusMention(
            String targetJid, String statusMsgId) {
        String target = StatusMessages.bare(targetJid);
        if (target == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("invalid status mention target: " + targetJid));
        }
        String own = c.identityOps.ownJidFor(target);
        Wa.Message notice = StatusMessages.statusMentionMessage(target, statusMsgId, own);
        return target.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(target, notice)
            : c.messageOps.sendDmMessage(target, notice);
    }

    /** Deletes an own personal Status from the original audience. */
    public CompletableFuture<String> deleteStatus(
            String statusMsgId, List<String> audienceJids) {
        Wa.Message revoke = StatusMessages.revokeMessage(
            StatusMessages.STATUS_BROADCAST_JID, statusMsgId, null, true);
        return sendPersonalStatus(revoke,
            StatusMessages.StatusSendOptions.audience(audienceJids),
            Map.of("edit", "7"));
    }

    List<String> resolveStatusAudience(List<String> audienceJids) {
        List<String> users = new ArrayList<>();
        for (String raw : audienceJids) {
            String bare = StatusMessages.bare(raw);
            if (bare != null && !users.contains(bare)) users.add(bare);
        }
        boolean hasLid = users.stream().anyMatch(j -> j.endsWith("@lid"));
        boolean hasPn = users.stream().anyMatch(j -> j.endsWith("@s.whatsapp.net"));
        if (hasPn) {
            List<String> asLid = new ArrayList<>();
            boolean allLid = true;
            for (String user : users) {
                if (user.endsWith("@lid")) {
                    asLid.add(user);
                } else {
                    Optional<String> lid = c.identityManager.lidForPn(user);
                    if (lid.isEmpty()) { allLid = false; break; }
                    if (!asLid.contains(lid.get())) asLid.add(lid.get());
                }
            }
            if (allLid) return StatusMessages.normalizeAudience(asLid);
            List<String> asPn = new ArrayList<>();
            boolean allPn = true;
            for (String user : users) {
                if (user.endsWith("@s.whatsapp.net")) {
                    asPn.add(user);
                } else {
                    Optional<String> pn = c.identityManager.pnForLid(user);
                    if (pn.isEmpty()) { allPn = false; break; }
                    if (!asPn.contains(pn.get())) asPn.add(pn.get());
                }
            }
            if (allPn) return StatusMessages.normalizeAudience(asPn);
        }
        return StatusMessages.normalizeAudience(users);
    }

    CompletableFuture<String> sendPersonalStatus(
            Wa.Message message, StatusMessages.StatusSendOptions options,
            Map<String, String> extraAttrs) {
        final List<String> audience;
        try {
            audience = resolveStatusAudience(options.audienceJids());
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        boolean lidAddressing = audience.get(0).endsWith("@lid");
        String own = c.identityOps.ownJidFor(audience.get(0));
        if (own == null || IdentityManager.isLid(own) != lidAddressing) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                lidAddressing
                    ? "own LID is unknown; cannot send LID-addressed status"
                    : "own PN JID is unknown; cannot send PN-addressed status"));
        }
        LinkedHashSet<String> bareUsers = new LinkedHashSet<>(audience);
        bareUsers.add(own);
        Wa.Message outbound = c.outboundOps.prepareOutbound(
            StatusMessages.STATUS_BROADCAST_JID, message);
        return c.identityOps.queryDevices(bareUsers).thenCompose(devicesMap -> {
            List<String> allDeviceJids = new ArrayList<>();
            for (String bareUser : bareUsers) {
                Jid base = Jid.parse(bareUser);
                if (base == null) continue;
                for (var device : devicesMap.getOrDefault(bareUser, List.of())) {
                    String deviceJid = device.asJid(base.user(), base.server()).asString();
                    if (!allDeviceJids.contains(deviceJid)) allDeviceJids.add(deviceJid);
                }
            }
            if (allDeviceJids.isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "no devices found for status audience"));
            }
            return c.identityOps.fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                String msgId = c.connectionOps.generateMessageId();
                c.messageSendLock.lock();
                try {
                    List<BinaryNode> extras = new ArrayList<>();
                    BinaryNode mentions = StatusMessages.mentionedUsersMetaNode(
                        options.mentionJids());
                    if (mentions != null) extras.add(mentions);
                    Map<String, String> attrs = new LinkedHashMap<>();
                    attrs.putAll(extraAttrs);
                    GroupSender.Result result = GroupSender.buildStanza(
                        c.protocolStore, c.senderKeyStore, c.creds, msgId,
                        StatusMessages.STATUS_BROADCAST_JID, allDeviceJids,
                        outbound, extras, attrs);
                    c.messageOps.send(result.stanza());
                    c.sentMessageCache.put(StatusMessages.STATUS_BROADCAST_JID,
                        msgId, outbound);
                    c.messageSecrets.captureOwn(StatusMessages.STATUS_BROADCAST_JID,
                        c.identityOps.ownJids(), msgId, outbound,
                        System.currentTimeMillis() / 1000L);
                    JaWaClient.LOG.info("Sent status id={} audience={} device(s)={} mentions={}",
                        msgId, audience.size(), allDeviceJids.size(),
                        options.mentionJids().size());
                    return msgId;
                } finally {
                    c.messageSendLock.unlock();
                }
            });
        });
    }

    public CompletableFuture<BinaryNode> updateProfileStatus(String statusText) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "status", "id", iqId),
            List.of(new BinaryNode("status", Map.of(), statusText.getBytes(StandardCharsets.UTF_8))));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<String> setStatusMessage(String statusText) {
        String escaped = statusText != null ? statusText.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") : "";
        String vars = "{\"input\":{\"text\":\"" + escaped + "\"}}";
        return c.connectionOps.sendMexQuery("9152604461510864", vars);
    }

    public CompletableFuture<String> fetchProfilePictureUrl(String targetJid) {
        String iqId = c.connectionOps.newIqId();
        List<BinaryNode> pictureChildren = c.privacyOps.privacyTokenEligible(targetJid)
            && c.retryOps.abPropBool(AbProps.PROFILE_PIC_PRIVACY_TOKEN, true)
            ? c.identityManager.validPrivacyToken(targetJid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", targetJid, "type", "get", "xmlns", "w:profile:picture", "id", iqId),
            List.of(new BinaryNode("picture", Map.of("type", "preview"), pictureChildren)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            var picNode = resp.child("picture");
            return picNode != null ? picNode.attr("url") : null;
        });
    }

    public CompletableFuture<BinaryNode> updateProfilePicture(byte[] imageBytes) {
        Jid myJid = Jid.parse(c.creds.meJid);
        String ownBareJid = myJid != null ? myJid.user() + "@s.whatsapp.net" : c.creds.meJid;
        return c.groupOps.updateGroupPicture(ownBareJid, imageBytes);
    }

    public CompletableFuture<BinaryNode> removeProfilePicture() {
        Jid myJid = Jid.parse(c.creds.meJid);
        String ownBareJid = myJid != null ? myJid.user() + "@s.whatsapp.net" : c.creds.meJid;
        return c.groupOps.removeGroupPicture(ownBareJid);
    }

    public CompletableFuture<BinaryNode> pinChat(String chatJid, boolean pin) {
        return c.retryOps.writeAppState(AppStateActions.pin(chatJid, pin));
    }

    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive) {
        return archiveChat(chatJid, archive, 0);
    }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read) {
        return markChatAsRead(chatJid, read, 0);
    }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read,
                                                        long lastMessageTimestampSec) {
        return c.retryOps.writeAppState(AppStateActions.markChatAsRead(chatJid, read, lastMessageTimestampSec));
    }

    public CompletableFuture<BinaryNode> saveContact(String chatJid, String fullName, String firstName) {
        return c.retryOps.writeAppState(AppStateActions.saveContact(chatJid, fullName, firstName));
    }

    public CompletableFuture<BinaryNode> removeContact(String chatJid) {
        return c.retryOps.writeAppState(AppStateActions.removeContact(chatJid));
    }

    /** Assigns a chat to an SMB agent (null/blank agent unassigns) via app-state. */
    public CompletableFuture<BinaryNode> assignChat(String chatJid, String deviceAgentId) {
        return c.retryOps.writeAppState(AppStateActions.chatAssignment(chatJid, deviceAgentId));
    }

    /** Marks an assigned chat opened/closed for an agent via app-state. */
    public CompletableFuture<BinaryNode> setChatAssignmentOpened(String chatJid,
                                                                 String agentId, boolean opened) {
        return c.retryOps.writeAppState(AppStateActions.chatAssignmentOpened(chatJid, agentId, opened));
    }

    public CompletableFuture<BinaryNode> starMessage(String chatJid, String msgId, boolean star) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode item = new BinaryNode("star", Map.of("jid", chatJid, "id", msgId, "action", star ? "star" : "unstar"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> deleteChat(String chatJid) {
        c.messageSecrets.deleteChat(chatJid);
        String iqId = c.connectionOps.newIqId();
        BinaryNode item = new BinaryNode("chat", Map.of("jid", chatJid, "action", "delete"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> clearChat(String chatJid) {
        c.messageSecrets.deleteChat(chatJid);
        String iqId = c.connectionOps.newIqId();
        BinaryNode item = new BinaryNode("chat", Map.of("jid", chatJid, "action", "clear"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<Void> setDisappearingTimer(String chatJid, int timerSeconds) {
        if (chatJid == null) return CompletableFuture.completedFuture(null);
        setChatEphemeralTimer(chatJid, timerSeconds);
        if (chatJid.endsWith("@g.us")) {
            String iqId = c.connectionOps.newIqId();
            BinaryNode content = timerSeconds <= 0
                ? new BinaryNode("not_ephemeral", Map.of(), null)
                : new BinaryNode("ephemeral", Map.of("expiration", String.valueOf(timerSeconds)), null);
            BinaryNode iq = new BinaryNode("iq",
                Map.of("to", chatJid, "type", "set", "xmlns", "w:g2", "id", iqId),
                List.of(content));
            return c.connectionOps.sendIqAsync(iq).thenApply(res -> null);
        } else {
            Wa.Message msg = Wa.Message.newBuilder()
                .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                    .setType(Wa.Message.ProtocolMessage.Type.EPHEMERAL_SETTING)
                    .setEphemeralExpiration(timerSeconds)
                    .setEphemeralSettingTimestamp(System.currentTimeMillis() / 1000L))
                .build();
            return c.messageOps.sendMessage(chatJid, msg).thenApply(res -> null);
        }
    }

    void sendPresenceAvailable() {
        String name = (c.creds != null && c.creds.pushName != null && !c.creds.pushName.isBlank())
            ? c.creds.pushName
            : "JaWa";
        try {
            c.messageOps.send(new BinaryNode("presence", Map.of(
                "type", "available",
                "name", name
            ), null));
            JaWaClient.LOG.debug("Sent presence available (name=\"{}\")", name);
        } catch (RuntimeException e) {
            JaWaClient.LOG.warn("Failed to send presence available", e);
        }
    }

    static String inboundChatJid(BinaryNode message) {
        String from = message.attr("from");
        if (StatusMessages.STATUS_BROADCAST_JID.equals(from)) return from;
        if (from != null && from.endsWith("@g.us")) return from;
        String recipient = message.attr("recipient");
        if (recipient != null && !recipient.isBlank()) return recipient;
        return IdentityManager.bare(from);
    }

    /** Read/played receipt for a personal or group Status post. */
    public void sendStatusReceipt(String chatJid, String msgId,
                                  String authorJid, String type) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", msgId);
        attrs.put("type", type == null ? "read" : type);
        attrs.put("to", chatJid);
        attrs.put("class", "status");
        attrs.put("t", Long.toString(System.currentTimeMillis() / 1000));
        if (authorJid != null && !authorJid.isBlank()) {
            attrs.put("participant", authorJid);
        }
        c.messageOps.send(new BinaryNode("receipt", attrs, null));
    }

    public CompletableFuture<Map<String, ContactStatus>> isOnWhatsApp(
            Collection<String> phones) {
        String iqId = c.connectionOps.newIqId();
        String sid = c.connectionOps.newIqId();
        BinaryNode q = UsyncQuery.buildContactQuery(iqId, sid, phones);
        JaWaClient.LOG.debug("Sent contact check USync IQ id={} for {} phones", iqId, phones.size());
        return c.connectionOps.sendIqAsync(q).thenApply(UsyncQuery::parseContactResult);
    }

    public void sendChatPresence(String chatJid, ChatPresence state) {
        BinaryNode child;
        if (state == ChatPresence.COMPOSING) {
            child = new BinaryNode("composing", Map.of("media", "text"), null);
        } else if (state == ChatPresence.RECORDING) {
            child = new BinaryNode("composing", Map.of("media", "audio"), null);
        } else {
            child = new BinaryNode("paused", Map.of(), null);
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", chatJid);
        if (c.creds != null) {
            String from = chatJid != null && chatJid.endsWith("@lid") && c.creds.meLid != null
                ? IdentityManager.bare(c.creds.meLid) : IdentityManager.bare(c.creds.meJid);
            if (from != null) attrs.put("from", from);
        }
        BinaryNode stanza = new BinaryNode("chatstate", attrs, List.of(child));
        c.messageOps.send(stanza);
        JaWaClient.LOG.debug("Sent chat presence state={} to={}", state, chatJid);
    }

    public void sendPresence(boolean available) {
        BinaryNode stanza = new BinaryNode("presence", Map.of(
            "type", available ? "available" : "unavailable"
        ), null);
        c.messageOps.send(stanza);
        JaWaClient.LOG.debug("Sent presence type={}", available ? "available" : "unavailable");
    }

    public void subscribePresence(String jid) {
        if (jid == null) return;
        List<BinaryNode> children = c.privacyOps.privacyTokenEligible(jid)
            ? c.identityManager.validPrivacyToken(jid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode stanza = new BinaryNode("presence", Map.of(
            "type", "subscribe",
            "to", jid
        ), children);
        c.messageOps.send(stanza);
        JaWaClient.LOG.debug("Sent presence subscribe to={}", jid);
    }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid, boolean preview) {
        String iqId = c.connectionOps.newIqId();
        String type = preview ? "preview" : "image";
        List<BinaryNode> pictureChildren = c.privacyOps.privacyTokenEligible(targetJid)
            && c.retryOps.abPropBool(AbProps.PROFILE_PIC_PRIVACY_TOKEN, true)
            ? c.identityManager.validPrivacyToken(targetJid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", targetJid, "type", "get", "xmlns", "w:profile:picture", "id", iqId),
            List.of(new BinaryNode("picture", Map.of("type", type, "query", "url"), pictureChildren)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode pic = resp.child("picture");
            if (pic == null) return null;
            String id = pic.attr("id");
            String url = pic.attr("url");
            String picType = pic.attr("type");
            String directPath = pic.attr("direct_path");
            return new ProfilePictureInfo(id, url, picType, directPath);
        });
    }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid) {
        return getProfilePictureInfo(targetJid, false);
    }

    public CompletableFuture<Void> setDefaultDisappearingTimer(int seconds) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode node = new BinaryNode("disappearing_mode", Map.of(
            "duration", String.valueOf(seconds)
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "disappearing_mode"
        ), List.of(node));
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("Failed to set default disappearing timer: " + resp);
            }
        });
    }

    public CompletableFuture<String> getContactQrLink(boolean revoke) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of(
            "type", "contact",
            "action", revoke ? "revoke" : "get"
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "type", "set",
            "xmlns", "w:qr"
        ), List.of(qrNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode qr = resp.child("qr");
            if (qr == null) throw new IllegalStateException("no qr node in response: " + resp);
            String code = qr.attr("code");
            if (code == null) throw new IllegalStateException("no code in qr response");
            return "https://wa.me/qr/" + code;
        });
    }

    public CompletableFuture<ContactQrTarget> resolveContactQrLink(String codeOrUrl) {
        String code = codeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        String iqId = c.connectionOps.newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of(
            "code", code
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "type", "get",
            "xmlns", "w:qr"
        ), List.of(qrNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode qr = resp.child("qr");
            if (qr == null) throw new IllegalStateException("contact qr link not found: " + resp);
            return new ContactQrTarget(
                qr.attr("jid"),
                qr.attr("notify"),
                qr.attr("type")
            );
        });
    }

    public CompletableFuture<Map<String, UserInfo>>
            getUserInfo(Collection<String> targetJids) {
        String iqId = c.connectionOps.newIqId();
        String sid = c.connectionOps.newIqId();
        BinaryNode q = UsyncQuery.buildUserInfoQuery(iqId, sid, targetJids,
            jid -> c.privacyOps.privacyTokenEligible(jid)
                ? c.identityManager.validPrivacyToken(jid) : Optional.empty());
        JaWaClient.LOG.debug("Sent user-info query id={} for {} jids", iqId, targetJids.size());
        return c.connectionOps.sendIqAsync(q).thenApply(resp -> {
            var map = UsyncQuery.parseUserInfoResult(resp);
            for (var entry : map.entrySet()) {
                c.identityOps.learnIdentityPair(entry.getKey(), entry.getValue().lid(),
                    LidMapping.Source.USYNC);
            }
            return map;
        });
    }

    public CompletableFuture<UserInfo>
            getUserInfo(String targetJid) {
        return getUserInfo(List.of(targetJid))
            .thenApply(map -> map.get(targetJid));
    }

    public java.util.List<BusinessAgents.Assignment> getChatAssignments() {
        return c.businessAgents.assignments();
    }

    public java.util.List<String> getAssignedChats(String agentId) {
        return c.businessAgents.assignedChats(agentId);
    }

    public CompletableFuture<String> getStatus(String targetJid) {
        String iqId = c.connectionOps.newIqId();
        Map<String, String> attrs = new HashMap<>();
        if (targetJid != null && !targetJid.isBlank()) {
            attrs.put("jid", targetJid.contains("@") ? targetJid : targetJid + "@s.whatsapp.net");
        }
        BinaryNode statusNode = new BinaryNode("status", attrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "status", "id", iqId),
            List.of(statusNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode s = resp.child("status");
            return s != null ? s.textContent() : null;
        });
    }

    public CompletableFuture<Void> updatePushName(String newPushName) {
        if (c.creds == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        c.creds.pushName = newPushName;
        try {
            c.store.save(c.creds);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
        c.messageOps.send(new BinaryNode("presence", Map.of(
            "type", "available",
            "name", newPushName
        ), null));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive,
                                                     long lastMessageTimestampSec) {
        return c.retryOps.writeAppState(AppStateActions.archive(chatJid, archive, lastMessageTimestampSec));
    }

    public CompletableFuture<BinaryNode> muteChat(String chatJid, long durationSeconds) {
        long muteEndMs = durationSeconds == 0 ? 0
            : durationSeconds < 0 ? System.currentTimeMillis() + 365L * 24 * 3600 * 1000
            : System.currentTimeMillis() + durationSeconds * 1000;
        return c.retryOps.writeAppState(AppStateActions.mute(chatJid, muteEndMs));
    }
}
