package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.feature.abprops.AbProps;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.bot.ReportingToken;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.messaging.BroadcastLists;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.LinkPreview;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.MessageSender;
import id.jawa.feature.scheduled.ScheduledMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryEncoder;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.connection.FrameSocket;
import id.jawa.protocol.connection.NoiseTransport;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class MessageOps {

    private final JaWaClient c;

    MessageOps(JaWaClient c) {
        this.c = c;
    }

    public CompletableFuture<String> sendMessage(String chatJid, Wa.Message msg) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendMessage(
            MessageReceiver.Decoded target, Wa.Message msg) {
        String chatJid = target.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) {
                chatJid = j.user() + "@" + j.server();
            }
        }
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> relayMessage(String chatJid, Wa.Message msg) {
        if (msg == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message is required"));
        }
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> forwardMessage(String chatJid, Wa.Message msg) {
        try {
            return sendMessage(chatJid, MessageEncoder.forwarded(msg));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> forwardMessage(String chatJid,
                                                    MessageReceiver.Decoded source) {
        if (source == null || source.message() == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("source message is required"));
        }
        return forwardMessage(chatJid, source.message());
    }

    public CompletableFuture<List<String>> forwardMessage(
            List<String> chatJids, MessageReceiver.Decoded source) {
        List<CompletableFuture<String>> sent = new ArrayList<>();
        for (String chatJid : chatJids) sent.add(forwardMessage(chatJid, source));
        return CompletableFuture.allOf(sent.toArray(new CompletableFuture[0]))
            .thenApply(ignored -> sent.stream()
                .map(CompletableFuture::join).toList());
    }

    public CompletableFuture<String> pinMessage(String chatJid, String targetMsgId,
                                                String targetParticipant,
                                                boolean fromMe, boolean pin) {
        Wa.Message msg = MessageEncoder.pinInChatMessage(chatJid, targetMsgId,
            targetParticipant, fromMe, pin, System.currentTimeMillis());
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> pinMessage(MessageReceiver.Decoded target,
                                                boolean pin) {
        return pinMessage(target.chatJid(), target.msgId(),
            target.groupJid() != null ? target.senderJid() : null,
            c.identityOps.isOwnSender(target.senderJid()), pin);
    }

    public CompletableFuture<String> unpinMessage(MessageReceiver.Decoded target) {
        return pinMessage(target, false);
    }

    public CompletableFuture<String> keepMessage(String chatJid, String targetMsgId,
                                                 String targetParticipant,
                                                 boolean fromMe, boolean keep) {
        Wa.Message msg = MessageEncoder.keepInChatMessage(chatJid, targetMsgId,
            targetParticipant, fromMe, keep, System.currentTimeMillis());
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> keepMessage(MessageReceiver.Decoded target,
                                                 boolean keep) {
        return keepMessage(target.chatJid(), target.msgId(),
            target.groupJid() != null ? target.senderJid() : null,
            c.identityOps.isOwnSender(target.senderJid()), keep);
    }

    public CompletableFuture<String> unkeepMessage(MessageReceiver.Decoded target) {
        return keepMessage(target, false);
    }

    public CompletableFuture<String> sendBroadcastList(
            String listJid, List<String> recipients, Wa.Message message) {
        final String target;
        final List<String> audience;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
            audience = c.profileOps.resolveStatusAudience(
                BroadcastLists.normalizeRecipients(recipients));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        if (message == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message is required"));
        }
        boolean lidAddressing = audience.get(0).endsWith("@lid");
        String own = c.identityOps.ownJidFor(audience.get(0));
        if (own == null || IdentityManager.isLid(own) != lidAddressing) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                lidAddressing
                    ? "own LID is unknown; cannot send LID-addressed broadcast"
                    : "own PN JID is unknown; cannot send PN-addressed broadcast"));
        }
        LinkedHashSet<String> bareUsers = new LinkedHashSet<>(audience);
        bareUsers.add(own);
        Wa.Message outbound = c.outboundOps.prepareOutbound(target, message);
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
                    "no devices found for broadcast recipients"));
            }
            return c.identityOps.fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                String msgId = c.connectionOps.generateMessageId();
                c.messageSendLock.lock();
                try {
                    GroupSender.Result result = GroupSender.buildStanza(
                        c.protocolStore, c.senderKeyStore, c.creds, msgId,
                        target, allDeviceJids, outbound, List.of(), Map.of());
                    send(result.stanza());
                    c.sentMessageCache.put(target, msgId, outbound);
                    c.messageSecrets.captureOwn(target, c.identityOps.ownJids(), msgId, outbound,
                        System.currentTimeMillis() / 1000L);
                    JaWaClient.LOG.info("Sent broadcast id={} list={} recipients={} device(s)={}",
                        msgId, target, audience.size(), allDeviceJids.size());
                    return msgId;
                } finally {
                    c.messageSendLock.unlock();
                }
            });
        });
    }

    public CompletableFuture<String> sendBroadcastText(
            String listJid, List<String> recipients, String text) {
        return sendBroadcastList(listJid, recipients, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendBroadcastList(
            BroadcastLists.BroadcastList list, Wa.Message message) {
        return sendBroadcastList(list.listJid(), list.recipients(), message);
    }

    public CompletableFuture<String> saveBroadcastList(
            String listJid, String name, List<String> recipients) {
        final String target;
        final List<String> normalized;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
            normalized = BroadcastLists.normalizeRecipients(recipients);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return c.retryOps.writeAppState(AppStateActions.broadcastList(
            target, name, normalized, false)).thenApply(ignored -> target);
    }

    public CompletableFuture<String> createBroadcastList(
            String name, List<String> recipients) {
        return saveBroadcastList(null, name, recipients);
    }

    public CompletableFuture<BinaryNode> deleteBroadcastList(String listJid) {
        final String target;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return c.retryOps.writeAppState(AppStateActions.broadcastList(
            target, null, List.of(), true));
    }

    public CompletableFuture<String> sendText(String chatJid, String text) {
        return sendMessage(chatJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendText(
            MessageReceiver.Decoded target, String text) {
        return sendMessage(target, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendTextWithMentions(
            String chatJid, String text, List<String> mentionedBareJids) {
        Wa.Message msg = MessageEncoder.textWithMentions(text, mentionedBareJids);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     LinkPreview.Preview preview) {
        if (preview == null || preview.url() == null || preview.url().isBlank()) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("link preview url is required"));
        }
        byte[] thumbnail = preview.thumbnail();
        if (thumbnail == null || thumbnail.length == 0) {
            return sendBuiltMessage(chatJid, LinkPreview.build(text, preview, null));
        }
        String key = LinkPreview.cacheKey(thumbnail);
        LinkPreview.HqThumbnail cached = c.linkPreviewCache.get(key);
        if (cached != null) {
            return sendBuiltMessage(chatJid, LinkPreview.build(text, preview, cached));
        }
        return c.mediaOps.encryptAndUpload(thumbnail, MediaCrypto.MediaType.LINK_THUMBNAIL)
            .thenApply(upload -> {
                int[] size = LinkPreview.dimensions(thumbnail);
                LinkPreview.HqThumbnail hq = new LinkPreview.HqThumbnail(
                    upload.upload().directPath(), upload.enc().fileSha256(),
                    upload.enc().fileEncSha256(), upload.mediaKey(),
                    size[0], size[1], System.currentTimeMillis() / 1000L);
                c.linkPreviewCache.put(key, hq);
                return hq;
            })
            .exceptionally(error -> {
                JaWaClient.LOG.warn("Link preview HQ thumbnail upload failed, inline only: {}",
                    error.toString());
                return null;
            })
            .thenCompose(hq -> sendBuiltMessage(chatJid,
                LinkPreview.build(text, preview, hq)));
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     String url, String title,
                                                     String description,
                                                     byte[] thumbnail) {
        return sendLinkPreview(chatJid, text,
            new LinkPreview.Preview(url, title, description, thumbnail));
    }

    public CompletableFuture<String> scheduleMessage(String chatJid,
                                                     Wa.Message msg,
                                                     Instant sendAt) {
        if (chatJid == null || chatJid.endsWith("@newsletter")
                || "status@broadcast".equals(chatJid)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "Messages can only be scheduled in individual chats and groups"));
        }
        long timestamp = sendAt == null ? 0 : sendAt.getEpochSecond();
        if (timestamp <= System.currentTimeMillis() / 1000L) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "A message can only be scheduled for a time in the future"));
        }
        ScheduledMessages.Prepared prepared;
        try {
            prepared = ScheduledMessages.encrypt(msg);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        BinaryNode meta = ScheduledMessages.metaNode(prepared.revealKeyId(),
            timestamp, prepared.revealKey());
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, prepared.wrapped(), List.of(meta))
            : sendDmMessage(chatJid, prepared.wrapped(), List.of(meta), Map.of());
        return sent.thenApply(msgId -> {
            c.scheduledRevealKeyIds.put(chatJid + "|" + msgId,
                prepared.revealKeyId());
            return msgId;
        });
    }

    public CompletableFuture<String> scheduleText(String chatJid, String text,
                                                  Instant sendAt) {
        return scheduleMessage(chatJid, MessageEncoder.text(text), sendAt);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid,
                                                     String msgId) {
        String revealKeyId = c.scheduledRevealKeyIds.get(chatJid + "|" + msgId);
        if (revealKeyId == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "No scheduled message from this client has this key"));
        }
        return unscheduleMessage(chatJid, msgId, revealKeyId);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid,
                                                     String msgId,
                                                     String revealKeyId) {
        Wa.Message protocol = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(MessageEncoder.messageKey(chatJid, null, msgId, true))
                .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_UNSCHEDULE))
            .build();
        BinaryNode meta = ScheduledMessages.metaNode(revealKeyId, 0, null);
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, protocol, List.of(meta),
                Map.of("edit", "7"))
            : sendDmMessage(chatJid, protocol, List.of(meta),
                Map.of("edit", "7"));
        return sent.thenApply(id -> {
            c.scheduledRevealKeyIds.remove(chatJid + "|" + msgId);
            c.pendingScheduled.remove(revealKeyId);
            return null;
        });
    }

    BinaryNode withReportingToken(BinaryNode stanza, Wa.Message msg,
                                          String msgId, String senderJid,
                                          String chatJid) {
        if (!c.sendReportingTokens || !ReportingToken.eligible(msg)) return stanza;
        BinaryNode reporting = ReportingToken.node(msg, msgId, senderJid, chatJid);
        if (reporting == null) return stanza;
        List<BinaryNode> children = new ArrayList<>(stanza.childrenList());
        children.add(reporting);
        return new BinaryNode(stanza.tag(), stanza.attrs(), children);
    }

    String reportingSenderJid(String chatJid) {
        List<String> own = c.identityOps.ownJids();
        if (own.isEmpty()) return null;
        if (BotMessages.isBotJid(chatJid)) {
            for (String candidate : own) {
                if (IdentityManager.isLid(candidate)) return candidate;
            }
        }
        return c.identityOps.ownJidFor(chatJid);
    }

    /** Edits a message with arbitrary new content, including rich. */
    public CompletableFuture<String> sendEdit(
            String chatJid, String targetMsgId, Wa.Message newContent) {
        Wa.Message msg = MessageEncoder.edit(
            chatJid, targetMsgId, newContent, System.currentTimeMillis());
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    /** Quiz poll with a correct answer (V5, single selectable). */
    public CompletableFuture<String> sendQuiz(
            String chatJid, String name, List<String> options,
            String correctAnswer) {
        return sendMessage(chatJid,
            InteractiveMessages.quizMessage(name, options, correctAnswer));
    }

    public CompletableFuture<String> sendLocation(
            String chatJid, double latitude, double longitude, String name, String address) {
        Wa.Message msg = MessageEncoder.locationMessage(latitude, longitude, name, address);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, MessageEncoder.LiveLocation location) {
        try {
            return sendMessage(chatJid, MessageEncoder.liveLocationMessage(location));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, double latitude, double longitude, String caption,
            long sequenceNumber) {
        return sendLiveLocation(chatJid, new MessageEncoder.LiveLocation(
            latitude, longitude, caption, sequenceNumber));
    }

    public CompletableFuture<String>
            sendDmMessage(String toUser, Wa.Message msg) {
        return sendDmMessage(toUser, msg, List.of(), Map.of());
    }

    CompletableFuture<String> sendDmMessage(String toUser, Wa.Message msg,
                                            List<BinaryNode> extraNodes,
                                            Map<String, String> extraAttrs) {
        final Wa.Message outboundMsg = c.outboundOps.prepareOutbound(toUser,
            c.profileOps.wrapEphemeralIfNeeded(toUser, msg));
        String ownBareJid;
        if (toUser != null && toUser.endsWith("@lid") && c.creds.meLid != null && !c.creds.meLid.isBlank()) {
            Jid lidJid = Jid.parse(c.creds.meLid);
            ownBareJid = lidJid != null ? lidJid.user() + "@lid" : c.creds.meLid;
        } else {
            Jid myJid = Jid.parse(c.creds.meJid);
            if (myJid == null) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("creds.meJid invalid"));
            }
            ownBareJid = myJid.user() + "@" + Jid.SERVER_WHATSAPP;
        }
        boolean isSelfSend = toUser != null && toUser.equals(ownBareJid);
        List<String> queryTargets = isSelfSend
            ? List.of(toUser)
            : List.of(toUser, ownBareJid);

        Jid ownJidObj = Jid.parse(ownBareJid);
        String ownUser = ownJidObj != null ? ownJidObj.user() : "";
        Jid targetJidObj = Jid.parse(toUser);

        return c.identityOps.queryDevices(queryTargets).thenCompose(devicesMap -> {
            String resolvedRoutingJid = toUser;
            String resolvedEncryptionLid = null;
            if (toUser != null && toUser.endsWith("@lid")) {
                String mappedPn = c.identityManager.pnForLid(toUser).orElse(null);
                if (mappedPn != null && !mappedPn.isEmpty()) {
                    JaWaClient.LOG.debug("DM dual-identity resolved: route via PN {} but encrypt via LID {}", mappedPn, toUser);
                    resolvedRoutingJid = mappedPn;
                    resolvedEncryptionLid = toUser;
                }
            }
            final String finalRoutingJid = resolvedRoutingJid;
            final String finalEncryptionLid = resolvedEncryptionLid;

            Jid pnBase = Jid.parse(finalRoutingJid);
            Jid lidBase = finalEncryptionLid != null ? Jid.parse(finalEncryptionLid) : null;

            List<String> allDeviceJids = new ArrayList<>();
            List<String> encryptionDeviceJids = new ArrayList<>();

            for (var entry : devicesMap.entrySet()) {
                Jid base = Jid.parse(entry.getKey());
                if (base == null) continue;
                boolean isTarget = targetJidObj != null && base.user().equals(targetJidObj.user())
                    && base.server().equals(targetJidObj.server());
                Jid wireBase = base;
                Jid encBase = base;
                Jid ownWire = ownWireBase(base, ownBareJid, finalRoutingJid,
                    c.creds.meJid, c.creds.meLid);
                if (isTarget && finalEncryptionLid != null && pnBase != null && lidBase != null) {
                    wireBase = pnBase;
                    encBase = lidBase;
                } else if (ownWire != null) {
                    wireBase = ownWire;
                    Jid ownLid = Jid.parse(c.creds.meLid);
                    if (ownLid != null) encBase = ownLid;
                } else if (Jid.SERVER_WHATSAPP.equals(base.server())) {
                    String mappedLid = c.identityManager.lidForPn(entry.getKey()).orElse(null);
                    Jid parsedLid = Jid.parse(mappedLid);
                    if (parsedLid != null) encBase = parsedLid;
                }

                for (var d : entry.getValue()) {
                    allDeviceJids.add(d.asJid(wireBase.user(), wireBase.server()).asString());
                    encryptionDeviceJids.add(d.asJid(encBase.user(), encBase.server()).asString());
                }
            }
            if (BotMessages.isBotJid(toUser)
                    && allDeviceJids.stream().noneMatch(jid -> jid.startsWith(
                        BotMessages.bare(toUser).split("@")[0] + "@"))
                    && allDeviceJids.stream().noneMatch(jid -> jid.startsWith(
                        BotMessages.bare(toUser).split("@")[0] + ":"))) {
                allDeviceJids.add(BotMessages.bare(toUser));
                encryptionDeviceJids.add(BotMessages.bare(toUser));
            }

            return c.identityOps.fetchBundlesAndInstallSessions(encryptionDeviceJids).thenApply(addresses -> {
                String msgId = c.connectionOps.generateMessageId();
                c.messageSendLock.lock();
                try {
                    PrivacyToken privacyToken = c.privacyOps.privacyTokenEligible(toUser)
                        && c.retryOps.abPropBool(AbProps.PRIVACY_TOKEN_ON_1TO1, true)
                        && !outboundMsg.hasProtocolMessage()
                        ? c.identityManager.validPrivacyToken(toUser).orElse(null)
                        : null;
                    MessageSender.Result result = MessageSender.buildDualIdentityStanza(
                        c.protocolStore, c.creds, msgId, finalRoutingJid,
                        allDeviceJids, encryptionDeviceJids, outboundMsg, privacyToken,
                        extraNodes, extraAttrs);
                    if (c.privacyOps.privacyTokenEligible(toUser)) {
                        c.pendingDmRecipients.put(msgId, toUser);
                    }
                    send(withReportingToken(result.stanza(), outboundMsg,
                        msgId, reportingSenderJid(toUser), toUser));
                    c.sentMessageCache.put(toUser, msgId, outboundMsg);
                    if (!result.failedRecipients().isEmpty()) {
                        JaWaClient.LOG.warn("DM {} could not be encrypted for {} device(s) {}; "
                                + "they can recover via retry receipt",
                            msgId, result.failedRecipients().size(),
                            result.failedRecipients());
                    }
                    c.messageSecrets.captureOwn(toUser, c.identityOps.ownJids(), msgId,
                        outboundMsg, System.currentTimeMillis() / 1000L);
                    c.privacyOps.issuePrivacyTokenAfterDm(toUser, outboundMsg);
                    int ownCount = IdentityOps.countOwnDevices(allDeviceJids, ownUser);
                    JaWaClient.LOG.info("Sent message id={} to={} ({} device(s) total, {} own-companion DSM)",
                        msgId, finalRoutingJid, allDeviceJids.size(),
                        Math.max(0, ownCount - 1));
                    return msgId;
                } finally {
                    c.messageSendLock.unlock();
                }
            });
        });
    }

    static Jid ownWireBase(Jid base, String ownBareJid, String routingJid,
                           String meJid, String meLid) {
        if (base == null || ownBareJid == null || routingJid == null) return null;
        Jid own = Jid.parse(ownBareJid);
        Jid routing = Jid.parse(routingJid);
        if (own == null || routing == null) return null;
        if (!base.user().equals(own.user()) || !base.server().equals(own.server())) {
            return null;
        }
        if (routing.server().equals(base.server())) return base;
        Jid mapped = Jid.SERVER_WHATSAPP.equals(routing.server())
            ? Jid.parse(meJid) : Jid.parse(meLid);
        return mapped != null && routing.server().equals(mapped.server())
            ? Jid.of(mapped.user(), routing.server()) : base;
    }

    public CompletableFuture<String> sendReaction(
            String chatJid,
            String targetMsgId,
            String targetParticipant,
            boolean fromMe,
            String emoji) {
        long ts = System.currentTimeMillis();
        String participant = targetParticipant;
        if (chatJid.endsWith("@g.us") && participant != null
                && !participant.endsWith("@lid")) {
            // Other people's messages in LID-addressed groups are keyed
            // by author LID. Own messages omit participant entirely
            // (handled in MessageEncoder.reaction).
            participant = c.identityManager.lidForPn(participant).orElse(participant);
        }
        Wa.Message msg = MessageEncoder.reaction(
            chatJid, targetMsgId, participant, fromMe, emoji, ts);
        if (chatJid.endsWith("@g.us")) {
            return c.groupOps.sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendReaction(
            MessageReceiver.Decoded target, String emoji) {
        String chatJid = target.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        boolean fromMe = c.identityOps.isOwnSender(target.senderJid());
        String targetParticipant = target.groupJid() != null ? target.senderJid() : null;
        return sendReaction(chatJid, target.msgId(), targetParticipant, fromMe, emoji);
    }

    public CompletableFuture<String> sendReply(
            String chatJid,
            String text,
            String quotedMsgId,
            String quotedSender,
            String quotedText) {
        Wa.Message msg = MessageEncoder.reply(
            text, quotedMsgId, quotedSender, quotedText);
        if (chatJid.endsWith("@g.us")) {
            return c.groupOps.sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendReply(
            MessageReceiver.Decoded target, String text) {
        String chatJid = target.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        String quotedSender = target.groupJid() != null ? target.senderJid() : null;
        String quotedText = target.text() != null ? target.text() : "";
        return sendReply(chatJid, text, target.msgId(), quotedSender, quotedText);
    }

    public CompletableFuture<String> sendEdit(
            String chatJid,
            String targetMsgId,
            String newText) {
        Wa.Message inner = MessageEncoder.text(newText);
        Wa.Message msg = MessageEncoder.edit(
            chatJid, targetMsgId, inner, System.currentTimeMillis());
        if (chatJid.endsWith("@g.us")) {
            return c.groupOps.sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendEdit(
            MessageReceiver.Decoded target, String newText) {
        String chatJid = target.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        return sendEdit(chatJid, target.msgId(), newText);
    }

    CompletableFuture<String> sendBuiltMessage(
            String chatJid, Wa.Message msg) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendRevoke(
            String chatJid,
            String targetMsgId,
            String targetParticipant,
            boolean fromMe) {
        Wa.Message msg = MessageEncoder.revoke(
            chatJid, targetMsgId, targetParticipant, fromMe);
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
        return sent.thenApply(id -> {
            c.messageSecrets.deleteMessage(chatJid, targetMsgId);
            return id;
        });
    }

    public CompletableFuture<String> sendRevoke(
            MessageReceiver.Decoded target) {
        if (target.isPersonalStatus()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "deleting a personal status needs the original audience: use deleteStatus(msgId, audienceJids)"));
        }
        if (target.isGroupStatus() && target.groupJid() != null) {
            boolean own = c.identityOps.isOwnSender(target.senderJid());
            return c.groupOps.deleteGroupStatus(target.groupJid(), target.msgId(),
                target.senderJid(), own);
        }
        String chatJid = target.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        boolean fromMe = c.identityOps.isOwnSender(target.senderJid());
        String targetParticipant = target.groupJid() != null ? target.senderJid() : null;
        return sendRevoke(chatJid, target.msgId(), targetParticipant, fromMe);
    }

    public boolean send(BinaryNode node) {
        synchronized (c) {
            NoiseTransport transport = c.transport;
            FrameSocket frame = c.frame;
            if (transport == null || frame == null) {
                JaWaClient.LOG.warn("Cannot send node while transport/frame is not connected");
                return false;
            }
            byte[] plain = BinaryEncoder.encode(node);
            byte[] enc = transport.encrypt(plain);
            frame.send(enc);
            return true;
        }
    }
}
