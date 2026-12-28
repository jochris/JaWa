package id.jawa.client;

import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.media.MediaMessages;
import id.jawa.feature.messaging.BroadcastLists;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.LinkPreview;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.status.StatusMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Service managing core message transmission, replies, interactive buttons, carousels, receipts, and status stories.
 */
public final class MessagingService {

    private final JaWaClient client;

    MessagingService(JaWaClient client) {
        this.client = client;
    }

    /**
     * Sends a raw Protobuf message to a conversation.
     *
     * @param chatJid Target recipient conversation JID
     * @param msg Structured Wa.Message payload
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendMessage(String chatJid, Wa.Message msg) {
        return client.messageOps.sendMessage(chatJid, msg);
    }

    /**
     * Sends a Protobuf message replying directly to a decoded incoming message.
     *
     * @param target Decoded incoming message
     * @param msg Structured Wa.Message payload
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendMessage(MessageReceiver.Decoded target, Wa.Message msg) {
        return client.messageOps.sendMessage(target, msg);
    }

    /**
     * Sends a plain text message to a conversation.
     *
     * @param chatJid Target recipient conversation JID
     * @param text Text body
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> relayMessage(String chatJid, Wa.Message msg) {
        return client.messageOps.relayMessage(chatJid, msg);
    }

    public CompletableFuture<String> forwardMessage(String chatJid, Wa.Message msg) {
        return client.messageOps.forwardMessage(chatJid, msg);
    }

    public CompletableFuture<String> forwardMessage(String chatJid,
                                                    MessageReceiver.Decoded source) {
        return client.messageOps.forwardMessage(chatJid, source);
    }

    public CompletableFuture<List<String>> forwardMessage(
            List<String> chatJids, MessageReceiver.Decoded source) {
        return client.messageOps.forwardMessage(chatJids, source);
    }

    public CompletableFuture<String> pinMessage(String chatJid, String targetMsgId,
                                                String targetParticipant,
                                                boolean fromMe, boolean pin) {
        return client.messageOps.pinMessage(chatJid, targetMsgId, targetParticipant, fromMe, pin);
    }

    public CompletableFuture<String> pinMessage(MessageReceiver.Decoded target,
                                                boolean pin) {
        return client.messageOps.pinMessage(target, pin);
    }

    public CompletableFuture<String> unpinMessage(MessageReceiver.Decoded target) {
        return client.messageOps.unpinMessage(target);
    }

    public CompletableFuture<String> keepMessage(String chatJid, String targetMsgId,
                                                 String targetParticipant,
                                                 boolean fromMe, boolean keep) {
        return client.messageOps.keepMessage(chatJid, targetMsgId, targetParticipant, fromMe, keep);
    }

    public CompletableFuture<String> keepMessage(MessageReceiver.Decoded target,
                                                 boolean keep) {
        return client.messageOps.keepMessage(target, keep);
    }

    public CompletableFuture<String> unkeepMessage(MessageReceiver.Decoded target) {
        return client.messageOps.unkeepMessage(target);
    }

    public CompletableFuture<String> sendBroadcastList(
            String listJid, List<String> recipients, Wa.Message message) {
        return client.messageOps.sendBroadcastList(listJid, recipients, message);
    }

    public CompletableFuture<String> sendBroadcastText(
            String listJid, List<String> recipients, String text) {
        return client.messageOps.sendBroadcastText(listJid, recipients, text);
    }

    public CompletableFuture<String> sendBroadcastList(
            BroadcastLists.BroadcastList list, Wa.Message message) {
        return client.messageOps.sendBroadcastList(list, message);
    }

    public CompletableFuture<String> saveBroadcastList(
            String listJid, String name, List<String> recipients) {
        return client.messageOps.saveBroadcastList(listJid, name, recipients);
    }

    public CompletableFuture<String> createBroadcastList(
            String name, List<String> recipients) {
        return client.messageOps.createBroadcastList(name, recipients);
    }

    public CompletableFuture<BinaryNode> deleteBroadcastList(String listJid) {
        return client.messageOps.deleteBroadcastList(listJid);
    }

    public CompletableFuture<String> sendText(String chatJid, String text) {
        return client.messageOps.sendText(chatJid, text);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     LinkPreview.Preview preview) {
        return client.messageOps.sendLinkPreview(chatJid, text, preview);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     String url, String title,
                                                     String description,
                                                     byte[] thumbnail) {
        return client.messageOps.sendLinkPreview(chatJid, text, url, title, description, thumbnail);
    }

    public CompletableFuture<String> scheduleMessage(String chatJid,
                                                     Wa.Message msg,
                                                     Instant sendAt) {
        return client.messageOps.scheduleMessage(chatJid, msg, sendAt);
    }

    public CompletableFuture<String> scheduleText(String chatJid, String text,
                                                  Instant sendAt) {
        return client.messageOps.scheduleText(chatJid, text, sendAt);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid,
                                                     String msgId) {
        return client.messageOps.unscheduleMessage(chatJid, msgId);
    }

    /**
     * Sends a plain text message to the originating chat of an incoming message.
     *
     * @param target Decoded incoming message
     * @param text Text body
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendText(MessageReceiver.Decoded target, String text) {
        return client.messageOps.sendText(target, text);
    }

    /**
     * Sends a text message with mentioned user tags.
     *
     * @param chatJid Target recipient conversation JID
     * @param text Text body containing '@number' mentions
     * @param mentionedJids List of participant JIDs tagged in the message
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendTextWithMentions(String chatJid, String text, List<String> mentionedJids) {
        return client.messageOps.sendTextWithMentions(chatJid, text, mentionedJids);
    }

    /**
     * Sends a quoted reply referencing an earlier message.
     *
     * @param chatJid Target recipient conversation JID
     * @param text Reply text
     * @param quotedMsgId Message ID of the quoted message
     * @param quotedSenderJid Participant JID of the quoted message author
     * @param quotedText Preview text of the quoted message
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendReply(String chatJid, String text, String quotedMsgId, String quotedSenderJid, String quotedText) {
        return client.messageOps.sendReply(chatJid, text, quotedMsgId, quotedSenderJid, quotedText);
    }

    /**
     * Sends a quoted reply without preview text.
     *
     * @param chatJid Target recipient conversation JID
     * @param text Reply text
     * @param quotedMsgId Message ID of the quoted message
     * @param quotedSenderJid Participant JID of the quoted message author
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendReply(String chatJid, String text, String quotedMsgId, String quotedSenderJid) {
        return client.messageOps.sendReply(chatJid, text, quotedMsgId, quotedSenderJid, "");
    }

    /**
     * Sends a quoted reply replying to a decoded incoming message.
     *
     * @param target Decoded incoming message
     * @param text Reply text
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendReply(MessageReceiver.Decoded target, String text) {
        return client.messageOps.sendReply(target, text);
    }

    /**
     * Sends an interactive poll with single or multiple choice options.
     *
     * @param chatJid Target recipient conversation JID
     * @param title Poll question
     * @param options List of answer choices
     * @param selectableCount Maximum number of answers a respondent can select (1 for single choice)
     * @return CompletableFuture resolving to sent message ID
     */

    /** Sends an AI rich response message. */
    public CompletableFuture<String> sendRichResponse(
            String chatJid, List<RichMessage.Submessage> submessages) {
        return client.interactiveOps.sendRichResponse(chatJid, submessages);
    }

    /** Sends a rich message with a unified-response JSON payload. */
    public CompletableFuture<String> sendRichUnified(
            String chatJid, String json, List<RichMessage.Submessage> fallback) {
        return client.interactiveOps.sendRichUnified(chatJid, json, fallback);
    }

    /** Prompts a bot JID directly; replies stream via onBotChunk. */
    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text) {
        return client.interactiveOps.sendBotPrompt(botJid, personaId, text, null);
    }

    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text, String threadId) {
        return client.interactiveOps.sendBotPrompt(botJid, personaId, text, threadId);
    }

    /** Prompts Meta AI with discovery and fallback identity. */
    public CompletableFuture<String> sendMetaAiPrompt(String text) {
        return client.interactiveOps.sendMetaAiPrompt(text);
    }

    public CompletableFuture<String> sendMetaAiPrompt(String text,
                                                      String threadId) {
        return client.interactiveOps.sendMetaAiPrompt(text, threadId);
    }

    /** Invokes a bot inline in a group via mention plus sidecar. */
    public CompletableFuture<String> invokeBotInGroup(
            String groupJid, String botJid, String personaId, String text) {
        return client.groupOps.invokeBotInGroup(groupJid, botJid, personaId, text);
    }

    /** Edits a message with arbitrary content, including rich. */
    public CompletableFuture<String> sendEdit(
            String chatJid, String targetMsgId, Wa.Message newContent) {
        return client.messageOps.sendEdit(chatJid, targetMsgId, newContent);
    }

    public CompletableFuture<String> sendPoll(String chatJid, String title, List<String> options, int selectableCount) {
        return client.interactiveOps.sendPoll(chatJid, title, options, selectableCount);
    }

    /** Extended poll (V6 end time / hidden voters / add-option). */
    public CompletableFuture<String> sendAdvancedPoll(String chatJid, String title,
            List<String> options, int selectableCount,
            InteractiveMessages.PollOptions pollOptions) {
        return client.interactiveOps.sendAdvancedPoll(chatJid, title, options,
            selectableCount, pollOptions);
    }

    /** Quiz poll with a correct answer. */
    public CompletableFuture<String> sendQuiz(String chatJid, String title,
            List<String> options, String correctAnswer) {
        return client.sendQuiz(chatJid, title, options, correctAnswer);
    }

    /** Image poll with one uploaded image per option. */
    public CompletableFuture<String> sendImagePoll(String chatJid, String title,
            List<JaWaClient.ImagePollOptionInput> options, int selectableCount) {
        return client.interactiveOps.sendImagePoll(chatJid, title, options, selectableCount);
    }

    /** Adds one option to an existing poll. */
    public CompletableFuture<String> addPollOption(String chatJid,
            String pollMsgId, String pollSenderJid, String optionName) {
        return client.interactiveOps.addPollOption(chatJid, pollMsgId, pollSenderJid, optionName);
    }

    /** Hydrated template message. */
    public CompletableFuture<String> sendTemplate(String chatJid, String title,
            String body, String footer, String templateId,
            List<InteractiveMessages.TemplateButton> buttons) {
        return client.interactiveOps.sendTemplate(chatJid, title, body, footer, templateId,
            buttons);
    }

    /** Calendar event. */
    public CompletableFuture<String> sendEvent(String chatJid,
            InteractiveMessages.EventDetails event) {
        return client.interactiveOps.sendEvent(chatJid, event);
    }

    /** Encrypted RSVP to a stored-secret event. */
    public CompletableFuture<String> sendEventRsvp(String chatJid,
            String eventMsgId, String eventSenderJid,
            InteractiveMessages.Rsvp rsvp, int extraGuests) {
        return client.interactiveOps.sendEventRsvp(chatJid, eventMsgId, eventSenderJid, rsvp,
            extraGuests);
    }

    /**
     * Votes on a poll whose creation secret is stored.
     *
     * @param chatJid Chat containing the poll
     * @param pollMsgId Poll creation message ID
     * @param pollSenderJid Poll creator JID
     * @param selectedOptions Selected option names
     * @return CompletableFuture resolving to vote message ID
     */
    public CompletableFuture<String> sendPollVote(String chatJid, String pollMsgId,
                                                  String pollSenderJid,
                                                  List<String> selectedOptions) {
        return client.interactiveOps.sendPollVote(chatJid, pollMsgId, pollSenderJid, selectedOptions);
    }

    /**
     * Votes on a received poll creation message.
     *
     * @param poll Decoded poll creation message
     * @param selectedOptions Selected option names
     * @return CompletableFuture resolving to vote message ID
     */
    public CompletableFuture<String> sendPollVote(MessageReceiver.Decoded poll,
                                                  List<String> selectedOptions) {
        return client.interactiveOps.sendPollVote(poll, selectedOptions);
    }

    /**
     * Decrypts an encrypted add-on (poll vote, enc reaction/comment, event
     * response, secret edit) when the parent secret is stored. Incoming
     * messages already carry this in {@code decoded.addon()} when possible.
     */
    public Optional<DecryptedAddon> decryptAddon(MessageReceiver.Decoded decoded) {
        return client.interactiveOps.decryptAddon(decoded);
    }

    /** Sends an encrypted reaction to a message whose secret is stored. */
    public CompletableFuture<String> sendEncReaction(String chatJid, String targetMsgId,
                                                     String targetSenderJid, String emoji) {
        return client.sendEncReaction(chatJid, targetMsgId, targetSenderJid, emoji);
    }

    /** Sends an encrypted comment to a message whose secret is stored. */
    public CompletableFuture<String> sendEncComment(String chatJid, String targetMsgId,
                                                    String targetSenderJid,
                                                    Wa.Message comment) {
        return client.interactiveOps.sendEncComment(chatJid, targetMsgId, targetSenderJid, comment);
    }

    /** Sends a secret-encrypted edit, falling back to a plain edit. */
    public CompletableFuture<String> sendSecretEdit(String chatJid, String targetMsgId,
                                                    String newText) {
        return client.interactiveOps.sendSecretEdit(chatJid, targetMsgId, newText);
    }

    /**
     * Sends geographical coordinates as a map location pin.
     *
     * @param chatJid Target recipient conversation JID
     * @param lat Latitude degrees
     * @param lng Longitude degrees
     * @param name Place name or venue title
     * @param address Full street address
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendLocation(String chatJid, double lat, double lng, String name, String address) {
        return client.messageOps.sendLocation(chatJid, lat, lng, name, address);
    }

    /**
     * Requests older messages of one chat from the primary phone; the
     * answer arrives through {@code Listener.onHistorySync}.
     */
    public CompletableFuture<String> requestHistorySync(String chatJid,
                                                        String oldestMsgId,
                                                        boolean oldestMsgFromMe,
                                                        int count,
                                                        long oldestMsgTimestampMs) {
        return client.requestHistorySync(chatJid, oldestMsgId,
            oldestMsgFromMe, count, oldestMsgTimestampMs);
    }

    /** Requests a full history sync from the primary phone. */
    public CompletableFuture<String> requestFullHistorySync() {
        return client.requestFullHistorySync();
    }

    /** Downloads and extracts one history chunk manually. */
    public CompletableFuture<HistorySyncManager.Chunk> downloadHistorySync(
            Wa.Message.HistorySyncNotification notification) {
        return client.downloadHistorySync(notification);
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, MessageEncoder.LiveLocation location) {
        return client.messageOps.sendLiveLocation(chatJid, location);
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, double latitude, double longitude, String caption,
            long sequenceNumber) {
        return client.messageOps.sendLiveLocation(
            chatJid, latitude, longitude, caption, sequenceNumber);
    }

    /**
     * Sends a contact vCard message.
     *
     * @param chatJid Target recipient conversation JID
     * @param displayName Contact card title
     * @param vcard Serialized vCard 3.0 string
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendContact(String chatJid, String displayName, String vcard) {
        return client.profileOps.sendContact(chatJid, displayName, vcard);
    }


    public CompletableFuture<String> sendContacts(
            String chatJid, String displayName,
            List<MessageEncoder.ContactCard> contacts) {
        return client.profileOps.sendContacts(chatJid, displayName, contacts);
    }

    public CompletableFuture<String> sendContacts(
            String chatJid, List<MessageEncoder.ContactCard> contacts) {
        return client.profileOps.sendContacts(chatJid, contacts);
    }

    /**
     * Sends an emoji reaction to an existing message.
     *
     * @param chatJid Target recipient conversation JID
     * @param targetMsgId Target message ID
     * @param targetParticipant Participant JID in group context
     * @param fromMe True if reacting to own message
     * @param emoji Reaction emoji string (e.g. "👍", "❤️"), or empty string to remove reaction
     * @return CompletableFuture resolving to reaction message ID
     */
    public CompletableFuture<String> sendReaction(String chatJid, String targetMsgId, String targetParticipant, boolean fromMe, String emoji) {
        return client.messageOps.sendReaction(chatJid, targetMsgId, targetParticipant, fromMe, emoji);
    }

    /**
     * Sends an emoji reaction replying to a decoded incoming message.
     *
     * @param target Decoded incoming message
     * @param emoji Reaction emoji string
     * @return CompletableFuture resolving to reaction message ID
     */
    public CompletableFuture<String> sendReaction(MessageReceiver.Decoded target, String emoji) {
        return client.messageOps.sendReaction(target, emoji);
    }

    /**
     * Sends an interactive single-select list menu message.
     *
     * @param chatJid Target recipient conversation JID
     * @param title List title
     * @param body Body description
     * @param footer Footer text
     * @param buttonText Prompt button label
     * @param sections Grouped sections and option rows
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendListMessage(String chatJid, String title, String body, String footer, String buttonText,
                                                     List<MessageEncoder.ListSection> sections) {
        return client.interactiveOps.sendListMessage(chatJid, title, body, footer, buttonText, sections);
    }

    /**
     * Sends an interactive Call-To-Action (CTA) URL / copy / call button message.
     *
     * @param chatJid Target recipient conversation JID
     * @param body Message body
     * @param footer Footer text
     * @param buttons List of CTA action buttons
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendCtaButtons(String chatJid, String body, String footer,
                                                    List<MessageEncoder.CtaButton> buttons) {
        return client.interactiveOps.sendCtaButtons(chatJid, body, footer, buttons);
    }

    public CompletableFuture<String> sendGalaxyMessage(String chatJid, String body, String footer,
                                                       InteractiveMessages.GalaxyFlow flow) {
        return client.interactiveOps.sendGalaxyMessage(chatJid, body, footer, flow);
    }

    public CompletableFuture<String> sendGalaxyMessage(String chatJid, String body, String footer,
                                                       InteractiveMessages.GalaxyFlow flow,
                                                       byte[] headerImageBytes, String mimetype) {
        return client.interactiveOps.sendGalaxyMessage(chatJid, body, footer, flow,
            headerImageBytes, mimetype);
    }

    /**
     * Sends interactive quick reply buttons.
     *
     * @param chatJid Target recipient conversation JID
     * @param body Message body
     * @param footer Footer text
     * @param buttons List of quick reply buttons
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendButtonsMessage(String chatJid, String body, String footer,
                                                       List<MessageEncoder.QuickReplyButton> buttons) {
        return client.interactiveOps.sendButtonsMessage(chatJid, body, footer, buttons);
    }

    /**
     * Sends an interactive horizontal multi-card carousel message with quoted context.
     *
     * @param chatJid Target recipient conversation JID
     * @param body Message body
     * @param footer Footer text
     * @param cards List of carousel card inputs
     * @param quoted Quoted message context info
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendCarousel(String chatJid, String body, String footer,
                                                 List<JaWaClient.CarouselCardInput> cards, Wa.ContextInfo quoted) {
        return client.interactiveOps.sendCarousel(chatJid, body, footer, cards, quoted);
    }

    /**
     * Sends an interactive horizontal multi-card carousel message.
     *
     * @param chatJid Target recipient conversation JID
     * @param body Message body
     * @param footer Footer text
     * @param cards List of carousel card inputs
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendCarousel(String chatJid, String body, String footer,
                                                 List<JaWaClient.CarouselCardInput> cards) {
        return client.interactiveOps.sendCarousel(chatJid, body, footer, cards, null);
    }

    /**
     * Edits the text content of a previously sent message.
     *
     * @param chatJid Target recipient conversation JID
     * @param targetMsgId Target message ID to modify
     * @param newText Replacement text body
     * @return CompletableFuture resolving to protocol edit message ID
     */
    public CompletableFuture<String> sendEdit(String chatJid, String targetMsgId, String newText) {
        return client.messageOps.sendEdit(chatJid, targetMsgId, newText);
    }

    /**
     * Edits the text content of an earlier message using its decoded representation.
     *
     * @param target Decoded target message
     * @param newText Replacement text body
     * @return CompletableFuture resolving to protocol edit message ID
     */
    public CompletableFuture<String> sendEdit(MessageReceiver.Decoded target, String newText) {
        return client.messageOps.sendEdit(target, newText);
    }

    /**
     * Revokes (deletes for everyone) a previously sent message.
     *
     * @param chatJid Target recipient conversation JID
     * @param targetMsgId Message ID to revoke
     * @param targetParticipant Participant JID in group context
     * @param fromMe True if revoking own message
     * @return CompletableFuture resolving to protocol revoke message ID
     */
    public CompletableFuture<String> sendRevoke(String chatJid, String targetMsgId, String targetParticipant, boolean fromMe) {
        return client.messageOps.sendRevoke(chatJid, targetMsgId, targetParticipant, fromMe);
    }

    /**
     * Revokes a message using its decoded representation.
     *
     * @param target Decoded target message
     * @return CompletableFuture resolving to protocol revoke message ID
     */
    public CompletableFuture<String> sendRevoke(MessageReceiver.Decoded target) {
        return client.messageOps.sendRevoke(target);
    }

    /**
     * Posts a text status update (WhatsApp story).
     *
     * @param text Story text body
     * @param backgroundArgb 32-bit ARGB background color (e.g. 0xFF007ACC)
     * @param fontType Font style index (0-5)
     * @return CompletableFuture resolving to story message ID
     */
    public CompletableFuture<String> sendStatusText(String text, int backgroundArgb, int fontType) {
        return client.profileOps.sendStatusText(text, backgroundArgb, fontType);
    }

    /**
     * Posts a media status update (image/video WhatsApp story).
     *
     * @param mediaMsg Prepared media Protobuf message payload
     * @return CompletableFuture resolving to story message ID
     */
    public CompletableFuture<String> sendStatusMedia(Wa.Message mediaMsg) {
        return client.mediaOps.sendStatusMedia(mediaMsg);
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            List<String> audienceJids) {
        return client.profileOps.sendStatusText(text, backgroundArgb, fontType, audienceJids);
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            StatusMessages.StatusSendOptions options) {
        return client.profileOps.sendStatusText(text, backgroundArgb, fontType, options);
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, List<String> audienceJids) {
        return client.mediaOps.sendStatusMedia(mediaMsg, audienceJids);
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, StatusMessages.StatusSendOptions options) {
        return client.mediaOps.sendStatusMedia(mediaMsg, options);
    }

    public CompletableFuture<String> sendStatus(
            Wa.Message message, StatusMessages.StatusSendOptions options) {
        return client.profileOps.sendStatus(message, options);
    }

    public CompletableFuture<String> sendStatus(
            Wa.Message message, List<String> audienceJids,
            List<String> mentionJids) {
        return client.profileOps.sendStatus(message, audienceJids, mentionJids);
    }

    public CompletableFuture<String> sendStatusMention(
            String targetJid, String statusMsgId) {
        return client.profileOps.sendStatusMention(targetJid, statusMsgId);
    }

    public CompletableFuture<String> sendGroupStatus(
            String groupJid, Wa.Message message) {
        return client.groupOps.sendGroupStatus(groupJid, message);
    }

    public CompletableFuture<String> sendGroupStatusText(
            String groupJid, String text, int backgroundArgb, int fontType) {
        return client.groupOps.sendGroupStatusText(groupJid, text, backgroundArgb, fontType);
    }

    public CompletableFuture<String> deleteStatus(
            String statusMsgId, List<String> audienceJids) {
        return client.profileOps.deleteStatus(statusMsgId, audienceJids);
    }

    public CompletableFuture<String> deleteGroupStatus(
            String groupJid, String statusMsgId, String authorJid,
            boolean fromMe) {
        return client.groupOps.deleteGroupStatus(groupJid, statusMsgId, authorJid, fromMe);
    }

    public void sendStatusReceipt(String chatJid, String msgId,
                                  String authorJid, String type) {
        client.profileOps.sendStatusReceipt(chatJid, msgId, authorJid, type);
    }

    /**
     * Transmits a read receipt (blue double ticks) for a message.
     *
     * @param chatJid Conversation JID
     * @param msgId Message ID
     * @param senderJid Sender participant JID
     */
    public void sendReadReceipt(String chatJid, String msgId, String senderJid) {
        client.retryOps.sendReadReceipt(chatJid, msgId, senderJid);
    }

    /**
     * Transmits a read receipt for a decoded incoming message.
     *
     * @param target Decoded message
     */
    public void sendReadReceipt(MessageReceiver.Decoded target) {
        client.retryOps.sendReadReceipt(target);
    }

    /**
     * Transmits a played receipt for an audio note or voice message.
     *
     * @param chatJid Conversation JID
     * @param msgId Message ID
     * @param senderJid Sender participant JID
     */
    public void sendPlayedReceipt(String chatJid, String msgId, String senderJid) {
        client.retryOps.sendPlayedReceipt(chatJid, msgId, senderJid);
    }

    /**
     * Transmits a played receipt for a decoded incoming message.
     *
     * @param target Decoded message
     */
    public void sendPlayedReceipt(MessageReceiver.Decoded target) {
        client.retryOps.sendPlayedReceipt(target);
    }

    /**
     * Transmits a batch read receipt acknowledging multiple message IDs at once.
     *
     * @param chatJid Conversation JID
     * @param msgIds List of message IDs to acknowledge
     * @param senderJid Sender participant JID
     */
    public void sendReadReceiptBatch(String chatJid, List<String> msgIds, String senderJid) {
        client.retryOps.sendReadReceiptBatch(chatJid, msgIds, senderJid);
    }

    /**
     * Stars or unstars a message in a conversation.
     *
     * @param chatJid Conversation JID
     * @param msgId Message ID
     * @param star True to star, false to unstar
     * @return CompletableFuture resolving to server BinaryNode response
     */
    public CompletableFuture<BinaryNode> starMessage(String chatJid, String msgId, boolean star) {
        return client.profileOps.starMessage(chatJid, msgId, star);
    }

    /**
     * Stars or unstars a decoded message.
     *
     * @param target Decoded message
     * @param star True to star, false to unstar
     * @return CompletableFuture resolving to server BinaryNode response
     */
    public CompletableFuture<BinaryNode> starMessage(MessageReceiver.Decoded target, boolean star) {
        String chatJid = target.chatJid();
        return client.profileOps.starMessage(chatJid, target.msgId(), star);
    }

    /**
     * Sends a WebP sticker to a conversation.
     *
     * @param chatJid Target recipient conversation JID
     * @param webpBytes WebP file bytes
     * @param isAnimated True if sticker is animated
     * @return CompletableFuture resolving to sent message ID
     */
    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes, boolean isAnimated) {
        return client.mediaOps.sendSticker(chatJid, webpBytes, isAnimated);
    }

    /**
     * Sends a static WebP sticker to a conversation.
     *
     * @param chatJid Target recipient conversation JID
     * @param webpBytes WebP file bytes
     * @return CompletableFuture resolving to sent message ID
     */

    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes,
                                                 boolean isAnimated,
                                                 MediaMessages.StickerMetadata metadata) {
        return client.mediaOps.sendSticker(chatJid, webpBytes, isAnimated, metadata);
    }

    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes) {
        return client.mediaOps.sendSticker(chatJid, webpBytes, false);
    }

    /**
     * Transmits a self read receipt synchronizing read state to other companion devices.
     *
     * @param chatJid Conversation JID
     * @param msgId Message ID
     */
    public void sendReadSelfReceipt(String chatJid, String msgId) {
        client.retryOps.sendReadSelfReceipt(chatJid, msgId);
    }

    /**
     * Transmits a self played receipt synchronizing playback state to other companion devices.
     *
     * @param chatJid Conversation JID
     * @param msgId Message ID
     */
    public void sendPlayedSelfReceipt(String chatJid, String msgId) {
        client.retryOps.sendPlayedSelfReceipt(chatJid, msgId);
    }

    /**
     * Sends a media retry receipt to request re-upload of expired media.
     *
     * @param messageId Message ID
     * @param chatJid Conversation JID
     * @param senderJid Sender participant JID
     * @param isFromMe True if own message
     * @param isGroup True if group
     * @param mediaKey 32-byte media key
     * @return CompletableFuture completing when sent
     */
    public CompletableFuture<Void> sendMediaRetryReceipt(String messageId, String chatJid, String senderJid,
                                                         boolean isFromMe, boolean isGroup, byte[] mediaKey) {
        return client.mediaOps.sendMediaRetryReceipt(messageId, chatJid, senderJid, isFromMe, isGroup, mediaKey);
    }

    /**
     * Sends a media retry receipt for a decoded target message.
     *
     * @param target Decoded message
     * @param mediaKey 32-byte media key
     * @return CompletableFuture completing when sent
     */
    public CompletableFuture<Void> sendMediaRetryReceipt(MessageReceiver.Decoded target, byte[] mediaKey) {
        return client.mediaOps.sendMediaRetryReceipt(target, mediaKey);
    }

    /**
     * Generates a 22-character unique message ID prefixed with "3EB0".
     *
     * @return Standard WhatsApp Web message ID string
     */
    /**
     * Sends a peer protocol message to the account's primary device.
     *
     * @param msg Protocol message payload
     * @return CompletableFuture resolving to the peer message ID
     */
    public CompletableFuture<String> sendPeerMessage(Wa.Message msg) {
        return client.retryOps.sendPeerMessage(msg);
    }

    /**
     * Asks the primary phone to resend an unavailable or undecryptable
     * message. Automatic recovery already covers inbound placeholders;
     * this is for manual requests.
     *
     * @return True when a request was queued
     */
    public boolean requestPlaceholderResend(String chatJid, String senderJid,
                                            String msgId, long timestampSeconds,
                                            boolean fromMe) {
        return client.retryOps.requestPlaceholderResend(chatJid, senderJid, msgId,
            timestampSeconds, fromMe);
    }

    /**
     * Sets the fallback lookup for retry receipts whose message has left
     * the recent-sent cache.
     */
    public void messageRetryLookup(RetryManager.MessageLookup lookup) {
        client.messageRetryLookup(lookup);
    }

    public String generateMessageId() {
        return client.connectionOps.generateMessageId();
    }
}
