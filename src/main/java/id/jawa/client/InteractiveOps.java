package id.jawa.client;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.BotListInfo;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.event.TypedEvents;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.MessageSecretCrypto;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

final class InteractiveOps {

    private final JaWaClient c;

    InteractiveOps(JaWaClient c) {
        this.c = c;
    }

    void learnBotThreadFrom(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null) return;
        learnBotThreadFromMessage(decoded.message(), decoded.chatJid());
    }

    void learnBotThreadFromMessage(Wa.Message message,
                                           String chatJid) {
        if (message == null) return;
        if (message.hasMessageContextInfo()) {
            for (Wa.ThreadID thread : message.getMessageContextInfo()
                    .getThreadIdList()) {
                if (thread.getThreadType() != Wa.ThreadID.ThreadType.AI_THREAD
                        || !thread.hasThreadKey()) continue;
                String remoteJid = thread.getThreadKey().getRemoteJid();
                String threadId = thread.getThreadKey().getId();
                String botJid = BotMessages.isBotJid(remoteJid)
                    ? remoteJid
                    : BotMessages.isBotJid(chatJid) ? chatJid : null;
                if (botJid != null && threadId != null
                        && !threadId.isBlank()) {
                    String previous = c.botThreadIds.put(
                        BotMessages.bare(botJid), threadId);
                    if (!threadId.equals(previous)) {
                        JaWaClient.LOG.info("Learned bot thread for {} from own message",
                            BotMessages.bare(botJid));
                    }
                }
            }
        }
        Wa.Message inner = null;
        if (message.hasDeviceSentMessage()
                && message.getDeviceSentMessage().hasMessage()) {
            inner = message.getDeviceSentMessage().getMessage();
            String destination = message.getDeviceSentMessage()
                .getDestinationJid();
            if (destination != null && !destination.isBlank()) {
                chatJid = destination;
            }
        } else if (message.hasBotInvokeMessage()
                && message.getBotInvokeMessage().hasMessage()) {
            inner = message.getBotInvokeMessage().getMessage();
        } else if (message.hasBotForwardedMessage()
                && message.getBotForwardedMessage().hasMessage()) {
            inner = message.getBotForwardedMessage().getMessage();
        } else if (message.hasEphemeralMessage()
                && message.getEphemeralMessage().hasMessage()) {
            inner = message.getEphemeralMessage().getMessage();
        } else if (message.hasViewOnceMessage()
                && message.getViewOnceMessage().hasMessage()) {
            inner = message.getViewOnceMessage().getMessage();
        } else if (message.hasViewOnceMessageV2()
                && message.getViewOnceMessageV2().hasMessage()) {
            inner = message.getViewOnceMessageV2().getMessage();
        } else if (message.hasDocumentWithCaptionMessage()
                && message.getDocumentWithCaptionMessage().hasMessage()) {
            inner = message.getDocumentWithCaptionMessage().getMessage();
        } else if (message.hasEditedMessage()
                && message.getEditedMessage().hasMessage()) {
            inner = message.getEditedMessage().getMessage();
        }
        if (inner != null && inner != message) {
            learnBotThreadFromMessage(inner, chatJid);
        }
    }

    void replayPendingBotChunks(String promptMessageId) {
        if (promptMessageId == null) return;
        java.util.List<JaWaClient.PendingBotChunk> pending =
            c.pendingBotChunks.remove(promptMessageId);
        if (pending == null || pending.isEmpty()) return;
        JaWaClient.LOG.info("Replaying {} buffered bot chunk(s) for prompt {}",
            pending.size(), promptMessageId);
        for (JaWaClient.PendingBotChunk chunk : pending) {
            handleBotChunk(chunk.stanza(), chunk.msmsg(), true);
        }
    }

    /** Sends an AI rich response message to any chat. */
    public CompletableFuture<String> sendRichResponse(
            String chatJid, List<RichMessage.Submessage> submessages) {
        return c.messageOps.sendMessage(chatJid, RichMessage.build(submessages));
    }

    /** Sends a rich message with a unified-response JSON payload. */
    public CompletableFuture<String> sendRichUnified(
            String chatJid, String json,
            List<RichMessage.Submessage> fallback) {
        return c.messageOps.sendMessage(chatJid, RichMessage.buildUnified(json, fallback));
    }

    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text, String threadId) {
        String resolvedBotJid = BotMessages.resolveBotJid(botJid, personaId);
        String resolvedThreadId = threadId != null && !threadId.isBlank()
            ? threadId
            : c.botThreadIds.computeIfAbsent(resolvedBotJid,
                key -> java.util.UUID.randomUUID().toString());
        c.botThreadIds.put(resolvedBotJid, resolvedThreadId);
        Wa.Message prompt = BotMessages.withBotThread(
            BotMessages.directPrompt(text, personaId, Bytes.random(32)),
            resolvedBotJid, resolvedThreadId);
        return c.messageOps.sendDmMessage(resolvedBotJid, prompt);
    }

    public String botThreadId(String botJid) {
        return c.botThreadIds.get(BotMessages.bare(botJid));
    }

    /** Prompts Meta AI, discovering the bot JID/persona when possible. */
    public CompletableFuture<String> sendMetaAiPrompt(String text) {
        return sendMetaAiPrompt(text, null);
    }

    public CompletableFuture<String> sendMetaAiPrompt(String text,
                                                      String threadId) {
        return getBotList().handle((bots, error) -> {
            if (error == null && bots != null) {
                for (BotListInfo bot : bots) {
                    if (bot.botJid() != null && bot.personaId() != null) {
                        return bot;
                    }
                }
            }
            return new BotListInfo(BotMessages.META_AI_PERSONA,
                BotMessages.META_AI_JID);
        }).thenCompose(bot -> sendBotPrompt(bot.botJid(), bot.personaId(),
            text, threadId));
    }

    BinaryNode buildBotSidecar(String botJid, List<String> botDevices,
                                       Wa.Message sidecarMessage) {
        List<BinaryNode> recipients = new ArrayList<>();
        byte[] padded = MessageEncoder.encode(sidecarMessage);
        for (String deviceJid : botDevices) {
            Jid jid = Jid.parse(deviceJid);
            if (jid == null) continue;
            try {
                var cipher = new org.whispersystems.libsignal.SessionCipher(
                    c.protocolStore, SessionBootstrap.addressFor(jid));
                var ciphertext = cipher.encrypt(padded);
                String type = ciphertext.getType()
                    == org.whispersystems.libsignal.protocol.CiphertextMessage
                        .PREKEY_TYPE ? "pkmsg" : "msg";
                recipients.add(new BinaryNode("to", Map.of("jid", deviceJid),
                    List.of(new BinaryNode("enc",
                        Map.of("v", "2", "type", type), ciphertext.serialize()))));
            } catch (Exception e) {
                JaWaClient.LOG.warn("Bot sidecar encrypt failed for {}: {}", deviceJid, e);
            }
        }
        if (recipients.isEmpty()) return null;
        return new BinaryNode("bot", Map.of(), recipients);
    }

    public CompletableFuture<String> sendPoll(
            String chatJid, String name, List<String> options, int selectableCount) {
        Wa.Message msg = MessageEncoder.pollMessage(name, options, selectableCount);
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, msg);
    }

    /** Extended poll: end time / hidden voters / add-option ride V6. */
    public CompletableFuture<String> sendAdvancedPoll(
            String chatJid, String name, List<String> options,
            int selectableCount, InteractiveMessages.PollOptions pollOptions) {
        return c.messageOps.sendMessage(chatJid, InteractiveMessages.pollMessage(
            name, options, selectableCount, pollOptions));
    }

    /**
     * Image poll: uploads each option image, sends the V3 image poll, then
     * sends one associated option-image child per option.
     */
    public CompletableFuture<String> sendImagePoll(
            String chatJid, String name, List<JaWaClient.ImagePollOptionInput> options,
            int selectableCount) {
        List<CompletableFuture<InteractiveMessages.ImagePollOption>> futures =
            new ArrayList<>();
        for (JaWaClient.ImagePollOptionInput in : options) {
            futures.add(c.mediaOps.encryptAndUpload(in.imageBytes(),
                    MediaCrypto.MediaType.IMAGE)
                .thenApply(u -> new InteractiveMessages.ImagePollOption(
                    in.name(), MessageEncoder.imageMessage(
                        u.upload().url(), u.upload().directPath(), u.mediaKey(),
                        u.enc().fileSha256(), u.enc().fileEncSha256(),
                        in.imageBytes().length,
                        in.mimetype() == null ? "image/jpeg" : in.mimetype(),
                        null).getImageMessage())));
        }
        return CompletableFuture.allOf(
                futures.toArray(new CompletableFuture<?>[0]))
            .thenCompose(v -> {
                List<InteractiveMessages.ImagePollOption> built =
                    BusinessOps.joinInOrder(futures);
                return c.messageOps.sendMessage(chatJid, InteractiveMessages.imagePollMessage(
                        name, built, selectableCount))
                    .thenCompose(pollMsgId -> {
                        String own = c.identityOps.ownJidFor(chatJid);
                        CompletableFuture<String> chain =
                            CompletableFuture.completedFuture(pollMsgId);
                        for (int i = 0; i < built.size(); i++) {
                            final int index = i;
                            chain = chain.thenCompose(id -> c.messageOps.sendMessage(chatJid,
                                InteractiveMessages.imagePollOptionMessage(
                                    chatJid, own, pollMsgId, true, index,
                                    built.get(index).image()))
                                .thenApply(childId -> pollMsgId));
                        }
                        return chain;
                    });
            });
    }

    /** Adds one option to an existing poll that allows additions. */
    public CompletableFuture<String> addPollOption(
            String chatJid, String pollMsgId, String pollSenderJid,
            String optionName) {
        return c.messageOps.sendMessage(chatJid, InteractiveMessages.pollAddOptionMessage(
            chatJid, pollSenderJid, pollMsgId, c.identityOps.isOwnSender(pollSenderJid),
            optionName));
    }

    /** Hydrated template message with quick-reply / URL / call buttons. */
    public CompletableFuture<String> sendTemplate(
            String chatJid, String title, String body, String footer,
            String templateId,
            List<InteractiveMessages.TemplateButton> buttons) {
        return c.messageOps.sendMessage(chatJid, InteractiveMessages.templateMessage(
            title, body, footer, templateId, buttons));
    }

    /** Calendar event; RSVPs decrypt via the stored message secret. */
    public CompletableFuture<String> sendEvent(
            String chatJid, InteractiveMessages.EventDetails event) {
        return c.messageOps.sendMessage(chatJid, InteractiveMessages.eventMessage(event));
    }

    /** Encrypted RSVP to an event whose secret is stored. */
    public CompletableFuture<String> sendEventRsvp(
            String chatJid, String eventMsgId, String eventSenderJid,
            InteractiveMessages.Rsvp rsvp, int extraGuests) {
        Optional<MessageSecretRecord> record =
            c.messageSecrets.find(chatJid, eventSenderJid, eventMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for event " + eventMsgId));
        }
        String modifier = c.identityOps.ownJidFor(record.get().senderJid());
        if (modifier == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.EVENT_RESPONSE, record.get().secret(),
            eventMsgId, record.get().senderJid(), modifier,
            InteractiveMessages.eventResponse(rsvp, extraGuests)
                .toByteArray());
        Wa.Message msg = Wa.Message.newBuilder()
            .setEncEventResponseMessage(
                Wa.Message.EncEventResponseMessage.newBuilder()
                    .setEventCreationMessageKey(MessageEncoder.messageKey(
                        chatJid, record.get().senderJid(), eventMsgId,
                        c.identityOps.isOwnSender(record.get().senderJid())))
                    .setEncPayload(ByteString.copyFrom(enc.encPayload()))
                    .setEncIv(ByteString.copyFrom(enc.encIv()))
                    .build())
            .build();
        return c.messageOps.sendMessage(chatJid, msg);
    }

    /**
     * Votes on a poll whose creation secret is stored. Selected options are
     * option names; they are hashed and encrypted with the poll secret.
     */
    public CompletableFuture<String> sendPollVote(
            String chatJid, String pollMsgId, String pollSenderJid,
            List<String> selectedOptions) {
        Optional<MessageSecretRecord> record =
            c.messageSecrets.find(chatJid, pollSenderJid, pollMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for poll " + pollMsgId));
        }
        String voter = c.identityOps.ownJidFor(record.get().senderJid());
        if (voter == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted vote = MessageSecretCrypto.encryptPollVote(
            record.get().secret(), pollMsgId, record.get().senderJid(), voter,
            selectedOptions);
        Wa.Message msg = MessageEncoder.pollVoteMessage(chatJid,
            record.get().senderJid(), pollMsgId,
            c.identityOps.isOwnSender(record.get().senderJid()), vote,
            System.currentTimeMillis());
        return c.messageOps.sendMessage(chatJid, msg);
    }

    /** Votes on a received (or own synced) poll creation message. */
    public CompletableFuture<String> sendPollVote(
            MessageReceiver.Decoded poll, List<String> selectedOptions) {
        String chatJid = poll.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        return sendPollVote(chatJid, poll.msgId(), poll.senderJid(), selectedOptions);
    }

    /** Manually decrypts an encrypted add-on on a decoded message. */
    public Optional<DecryptedAddon> decryptAddon(MessageReceiver.Decoded decoded) {
        if (decoded == null || decoded.message() == null) return Optional.empty();
        if (decoded.addon() != null) return Optional.of(decoded.addon());
        return c.messageSecrets.decryptAddon(decoded.chatJid(),
            decoded.senderJid(), c.identityOps.ownJids(), decoded.message());
    }

    /** Sends an encrypted comment targeting a message whose secret is stored. */
    public CompletableFuture<String> sendEncComment(
            String chatJid, String targetMsgId, String targetSenderJid,
            Wa.Message comment) {
        Optional<MessageSecretRecord> record =
            c.messageSecrets.find(chatJid, targetSenderJid, targetMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for " + targetMsgId));
        }
        String modifier = c.identityOps.ownJidFor(record.get().senderJid());
        if (modifier == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.ENC_COMMENT, record.get().secret(),
            targetMsgId, record.get().senderJid(), modifier,
            comment.toByteArray());
        return c.messageOps.sendMessage(chatJid, MessageEncoder.encCommentMessage(chatJid,
            record.get().senderJid(), targetMsgId,
            c.identityOps.isOwnSender(record.get().senderJid()), enc));
    }

    /**
     * Sends a secret-encrypted edit of an own message whose secret is stored.
     * Falls back to a plain protocol edit when no secret is known.
     */
    public CompletableFuture<String> sendSecretEdit(
            String chatJid, String targetMsgId, String newText) {
        String own = c.identityOps.ownJidFor(chatJid);
        Optional<MessageSecretRecord> record =
            c.messageSecrets.find(chatJid, own, targetMsgId);
        if (record.isEmpty() || own == null) {
            return c.messageOps.sendEdit(chatJid, targetMsgId, newText);
        }
        Wa.Message edited = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(MessageEncoder.messageKey(chatJid, own, targetMsgId, true))
                .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_EDIT)
                .setEditedMessage(MessageEncoder.text(newText))
                .setTimestampMs(System.currentTimeMillis()))
            .build();
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.MESSAGE_EDIT, record.get().secret(),
            targetMsgId, record.get().senderJid(), own, edited.toByteArray());
        return c.messageOps.sendMessage(chatJid, MessageEncoder.secretEncryptedMessage(chatJid,
            record.get().senderJid(), targetMsgId, true,
            Wa.Message.SecretEncryptedMessage.SecretEncType.MESSAGE_EDIT, enc));
    }

    public CompletableFuture<String> sendListMessage(
            String chatJid,
            String title,
            String body,
            String footer,
            String buttonText,
            List<MessageEncoder.ListSection> sections) {
        // Button list as native-flow single_select everywhere: the
        // legacy listMessage proto does not render on the phone apps in
        // private chats and is rejected by the server in groups.
        Wa.Message msg = MessageEncoder.buttonListMessage(
            title, body, footer, buttonText, sections);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendCtaButtons(
            String chatJid,
            String body,
            String footer,
            List<MessageEncoder.CtaButton> buttons) {
        Wa.Message msg = MessageEncoder.interactiveCtaButtons(body, footer, buttons);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendGalaxyMessage(
            String chatJid,
            String body,
            String footer,
            InteractiveMessages.GalaxyFlow flow) {
        Wa.Message msg = InteractiveMessages.galaxyMessage(body, footer, flow);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendGalaxyMessage(
            String chatJid,
            String body,
            String footer,
            InteractiveMessages.GalaxyFlow flow,
            byte[] headerImageBytes,
            String mimetype) {
        if (headerImageBytes == null || headerImageBytes.length == 0) {
            return sendGalaxyMessage(chatJid, body, footer, flow);
        }
        return c.mediaOps.encryptAndUpload(headerImageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(), u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    headerImageBytes.length,
                    mimetype == null || mimetype.isBlank() ? "image/jpeg" : mimetype,
                    null);
                Wa.Message msg = InteractiveMessages.galaxyMessage(
                    body, footer, flow, inner.getImageMessage());
                return chatJid.endsWith("@g.us")
                    ? c.groupOps.sendGroupMessage(chatJid, msg)
                    : c.messageOps.sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
            });
    }

    public CompletableFuture<String> sendCarousel(
            String chatJid,
            String body,
            String footer,
            List<JaWaClient.CarouselCardInput> inputs) {
        return sendCarousel(chatJid, body, footer, inputs, null);
    }

    public CompletableFuture<String> sendCarousel(
            String chatJid,
            String body,
            String footer,
            List<JaWaClient.CarouselCardInput> inputs,
            Wa.ContextInfo quoted) {
        List<CompletableFuture<MessageEncoder.CarouselCard>> futures =
            new ArrayList<>();
        for (JaWaClient.CarouselCardInput in : inputs) {
            boolean isVideo = in.mimetype() != null && in.mimetype().startsWith("video/");
            MediaCrypto.MediaType type = isVideo
                ? MediaCrypto.MediaType.VIDEO
                : MediaCrypto.MediaType.IMAGE;
            futures.add(c.mediaOps.encryptAndUpload(in.mediaBytes(), type).thenApply(u -> {
                if (isVideo) {
                    Wa.Message inner = MessageEncoder.videoMessage(
                        u.upload().url(), u.upload().directPath(),
                        u.mediaKey(),
                        u.enc().fileSha256(), u.enc().fileEncSha256(),
                        in.mediaBytes().length, in.mimetype(),
                        in.caption(), 0, 0, 0);
                    return new MessageEncoder.CarouselCard(
                        in.title(), in.caption(), null, inner.getVideoMessage(),
                        in.footer(), in.buttons());
                }
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    in.mediaBytes().length, in.mimetype(), in.caption());
                return new MessageEncoder.CarouselCard(
                    in.title(), in.caption(), inner.getImageMessage(), null,
                    in.footer(), in.buttons());
            }));
        }
        CompletableFuture<Void> all = CompletableFuture
            .allOf(futures.toArray(new CompletableFuture<?>[0]));
        return all.thenCompose(v -> {
            List<MessageEncoder.CarouselCard> cards = new ArrayList<>();
            for (var f : futures) cards.add(f.join());
            Wa.Message msg = MessageEncoder.interactiveCarousel(body, footer, cards);
            if (quoted != null) {
                msg = msg.toBuilder()
                    .setInteractiveMessage(msg.getInteractiveMessage().toBuilder().setContextInfo(quoted))
                    .build();
            }
            return c.messageOps.sendBuiltMessage(chatJid, msg);
        });
    }

    public CompletableFuture<String> sendButtonsMessage(
            String chatJid,
            String body,
            String footer,
            List<MessageEncoder.QuickReplyButton> buttons) {
        // Native-flow quick replies: the legacy buttonsMessage proto is
        // dropped by current WhatsApp clients in private chats.
        Wa.Message msg = MessageEncoder.replyButtonsMessage(body, footer, buttons);
        return chatJid.endsWith("@g.us")
            ? c.groupOps.sendGroupMessage(chatJid, msg)
            : c.messageOps.sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    void dispatchTypedEvents(List<Object> events) {
        for (Object event : events) {
            try {
                if (event instanceof TypedEvents.ChatUpsertEvent chat) {
                    c.listener.onChatUpsert(chat);
                } else if (event instanceof TypedEvents.ContactUpsertEvent contact) {
                    c.listener.onContactUpsert(contact);
                }
            } catch (Throwable t) {
                JaWaClient.LOG.warn("typed event listener threw", t);
            }
        }
    }

    public CompletableFuture<List<BotListInfo>> getBotList() {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "bot", "id", iqId),
            List.of(new BinaryNode("bot", Map.of("v", "2"), null)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode bot = resp.child("bot");
            if (bot == null) return List.of();
            List<BotListInfo> list = new ArrayList<>();
            for (BinaryNode section : bot.childrenList()) {
                if (!"section".equals(section.tag())) continue;
                for (BinaryNode b : section.childrenList()) {
                    if ("bot".equals(b.tag())) {
                        String personaId = b.attr("persona_id");
                        String jid = b.attr("jid");
                        if (personaId != null || jid != null) {
                            list.add(new BotListInfo(personaId, jid));
                        }
                    }
                }
            }
            return list;
        });
    }

    /** Decrypts a Meta AI {@code msmsg} streaming chunk and dispatches it. */
    void handleBotChunk(BinaryNode stanza,
                                BotMessages.MsmsgStanza msmsg,
                                boolean replay) {
        c.retryOps.sendAck(stanza);
        String chatJid = msmsg.chatJid();
        List<String> candidates = BotMessages.senderCandidates(
            msmsg.targetSenderJid(), c.identityOps.ownJids());
        // Also try LID/PN alternates of the recorded prompt sender.
        List<String> expanded = new ArrayList<>(candidates);
        for (String candidate : candidates) {
            c.identityManager.pnForLid(candidate)
                .ifPresent(pn -> { if (!expanded.contains(pn)) expanded.add(pn); });
            c.identityManager.lidForPn(candidate)
                .ifPresent(lid -> { if (!expanded.contains(lid)) expanded.add(lid); });
        }
        byte[] secret = null;
        String secretSender = null;
        if (msmsg.targetMessageId() != null) {
            java.util.List<String> chatCandidates = new ArrayList<>();
            chatCandidates.add(chatJid);
            for (String own : c.identityOps.ownJids()) {
                if (!chatCandidates.contains(own)) chatCandidates.add(own);
            }
            for (String candidate : expanded) {
                var record = java.util.Optional
                    .<id.jawa.domain.model.MessageSecretRecord>empty();
                for (String chatCandidate : chatCandidates) {
                    record = c.messageSecrets.find(chatCandidate, candidate,
                        msmsg.targetMessageId());
                    if (record.isPresent() && record.get().hasSecret()) break;
                }
                if (record.isPresent() && record.get().hasSecret()) {
                    secret = record.get().secret();
                    secretSender = record.get().senderJid();
                    break;
                }
            }
        }
        if (secret == null) {
            if (!replay && msmsg.targetMessageId() != null) {
                java.util.List<JaWaClient.PendingBotChunk> pending = c.pendingBotChunks
                    .computeIfAbsent(msmsg.targetMessageId(),
                        key -> java.util.Collections.synchronizedList(
                            new ArrayList<>()));
                synchronized (pending) {
                    if (pending.size() < 64) {
                        pending.add(new JaWaClient.PendingBotChunk(stanza, msmsg));
                    }
                }
                JaWaClient.LOG.warn("Bot chunk {} for prompt {} buffered: message secret missing",
                    msmsg.stanzaId(), msmsg.targetMessageId());
                return;
            }
            JaWaClient.LOG.warn("Bot chunk {} for prompt {} dropped: message secret missing",
                msmsg.stanzaId(), msmsg.targetMessageId());
            try {
                c.listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, msmsg.botJid(), msmsg.stanzaId(),
                    c.receiveOps.parseTimestamp(stanza), false, null, false,
                    "missing bot message secret"));
            } catch (Throwable t) {
                JaWaClient.LOG.warn("c.listener.onUndecryptable threw", t);
            }
            return;
        }
        List<String> keyIds = new ArrayList<>();
        keyIds.add(msmsg.keyMessageId());
        if (!keyIds.contains(msmsg.stanzaId())) keyIds.add(msmsg.stanzaId());
        if (msmsg.targetMessageId() != null
                && !keyIds.contains(msmsg.targetMessageId())) {
            keyIds.add(msmsg.targetMessageId());
        }
        List<String> senders = new ArrayList<>(expanded);
        if (secretSender != null && !senders.contains(secretSender)) {
            senders.add(0, secretSender);
        }
        Wa.Message decrypted = null;
        Exception failure = null;
        outer:
        for (String keyId : keyIds) {
            for (String sender : senders) {
                try {
                    decrypted = BotMessages.decryptMsmsg(secret, keyId, sender,
                        msmsg.botJid(), msmsg.envelope());
                    break outer;
                } catch (Exception e) {
                    failure = e;
                }
            }
        }
        if (decrypted == null) {
            JaWaClient.LOG.warn("Bot chunk {} decrypt failed: {}",
                msmsg.stanzaId(), failure == null ? "unknown" : failure.getMessage());
            try {
                c.listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, msmsg.botJid(), msmsg.stanzaId(),
                    c.receiveOps.parseTimestamp(stanza), false, null, false,
                    "msmsg decrypt failed"));
            } catch (Throwable t) {
                JaWaClient.LOG.warn("c.listener.onUndecryptable threw", t);
            }
            return;
        }
        BotMessages.Chunk chunk = c.botChunkAssembler.assemble(msmsg, decrypted);
        boolean group = chatJid != null && chatJid.endsWith("@g.us");
        long timestamp = msmsg.senderTimestampMs() > 0
            ? msmsg.senderTimestampMs() / 1000L : c.receiveOps.parseTimestamp(stanza);
        MessageReceiver.Decoded decoded = new MessageReceiver.Decoded(
            msmsg.botJid(), group ? chatJid : null,
            msmsg.firstChunkMessageId(), "msmsg", chunk.message(),
            chunk.assembledText(), null, timestamp);
        try { c.listener.onBotChunk(chunk); }
        catch (Throwable t) { JaWaClient.LOG.warn("c.listener.onBotChunk threw", t); }
        c.receiveOps.processDecoded(stanza, decoded, false);
    }
}
