package id.jawa.feature.messaging;


import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.payment.PaymentMessages;
import id.jawa.feature.status.StatusMessages;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.proto.Wa;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.AuthCreds;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.KyberPreKeyStore;
import id.jawa.feature.signal.PqxdhSession;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import id.jawa.feature.signal.SessionBootstrap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.DuplicateMessageException;
import org.whispersystems.libsignal.InvalidKeyException;
import org.whispersystems.libsignal.InvalidKeyIdException;
import org.whispersystems.libsignal.InvalidMessageException;
import org.whispersystems.libsignal.InvalidVersionException;
import org.whispersystems.libsignal.LegacyMessageException;
import org.whispersystems.libsignal.NoSessionException;
import org.whispersystems.libsignal.SessionCipher;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.UntrustedIdentityException;
import org.whispersystems.libsignal.groups.GroupCipher;
import org.whispersystems.libsignal.groups.GroupSessionBuilder;
import org.whispersystems.libsignal.groups.SenderKeyName;
import org.whispersystems.libsignal.groups.state.SenderKeyStore;
import org.whispersystems.libsignal.protocol.PreKeySignalMessage;
import org.whispersystems.libsignal.protocol.SenderKeyDistributionMessage;
import org.whispersystems.libsignal.protocol.SignalMessage;

import java.util.regex.Pattern;

/**
 * Decrypts and unpacks inbound Signal Protocol encrypted stanzas into structured {@link Decoded} messages.
 * <p>
 * Handles direct messages, sender-key group messages, pre-key sessions, and interactive callback responses.
 */
public final class MessageReceiver {

    private static final Logger LOG = LoggerFactory.getLogger(MessageReceiver.class);

    private MessageReceiver() {}

    public record Decoded(String senderJid, String groupJid, String msgId, String encType,
                          Wa.Message message, String text, InteractiveResponse interactive,
                          long timestamp, DecryptedAddon addon,
                          String unavailableRequestId, int retryCount,
                          StatusMessages.StatusKind statusKind,
                          boolean groupStatus, boolean statusMention,
                          boolean statusSessionScope, String destinationJid,
                          Wa.PaymentInfo paymentInfo, boolean pq) {
        public Decoded(String senderJid, String groupJid, String msgId, String encType,
                       Wa.Message message, String text, InteractiveResponse interactive,
                       long timestamp, DecryptedAddon addon,
                       String unavailableRequestId, int retryCount,
                       StatusMessages.StatusKind statusKind,
                       boolean groupStatus, boolean statusMention,
                       boolean statusSessionScope, String destinationJid,
                       Wa.PaymentInfo paymentInfo) {
            this(senderJid, groupJid, msgId, encType, message, text, interactive,
                timestamp, addon, unavailableRequestId, retryCount, statusKind,
                groupStatus, statusMention, statusSessionScope, destinationJid,
                paymentInfo, false);
        }

        public Decoded(String senderJid, String groupJid, String msgId, String encType,
                       Wa.Message message, String text, InteractiveResponse interactive,
                       long timestamp, DecryptedAddon addon,
                       String unavailableRequestId, int retryCount) {
            this(senderJid, groupJid, msgId, encType, message, text, interactive,
                timestamp, addon, unavailableRequestId, retryCount,
                StatusMessages.StatusKind.NONE, false, false, false, null, null,
                false);
        }
        public Decoded(String senderJid, String groupJid, String msgId, String encType,
                       Wa.Message message, String text, InteractiveResponse interactive,
                       long timestamp, DecryptedAddon addon) {
            this(senderJid, groupJid, msgId, encType, message, text, interactive,
                timestamp, addon, null, 0);
        }

        public Decoded(String senderJid, String groupJid, String msgId, String encType,
                       Wa.Message message, String text, InteractiveResponse interactive,
                       long timestamp) {
            this(senderJid, groupJid, msgId, encType, message, text, interactive,
                timestamp, null);
        }

        public Decoded(String senderJid, String groupJid, String msgId, String encType,
                       Wa.Message message, String text, InteractiveResponse interactive) {
            this(senderJid, groupJid, msgId, encType, message, text, interactive, 0L);
        }

        /** Copy with a decrypted encrypted add-on attached. */
        public Decoded withMessage(Wa.Message newMessage, String newText,
                                   long newTimestamp) {
            return new Decoded(senderJid, groupJid, msgId, encType, newMessage,
                newText, interactive, newTimestamp, addon,
                unavailableRequestId, retryCount, statusKind, groupStatus,
                statusMention, statusSessionScope, destinationJid, paymentInfo, pq);
        }

        public Decoded withAddon(DecryptedAddon decryptedAddon) {
            String addonText = text;
            if (decryptedAddon != null && decryptedAddon.message() != null) {
                String extracted = RichMessage.plainText(decryptedAddon.message());
                if (extracted != null) addonText = extracted;
            }
            return new Decoded(senderJid, groupJid, msgId, encType, message,
                addonText, interactive, timestamp, decryptedAddon,
                unavailableRequestId, retryCount, statusKind, groupStatus,
                statusMention, statusSessionScope, destinationJid, paymentInfo, pq);
        }

        /** Chat JID this message belongs to (group, Status, or DM sender). */
        public String chatJid() {
            if (statusKind == StatusMessages.StatusKind.PERSONAL) {
                return StatusMessages.STATUS_BROADCAST_JID;
            }
            if (destinationJid != null && !destinationJid.isBlank()) {
                return destinationJid;
            }
            return groupJid != null ? groupJid : senderJid;
        }

        public boolean isStatus() {
            return statusKind != StatusMessages.StatusKind.NONE;
        }

        public boolean isPersonalStatus() {
            return statusKind == StatusMessages.StatusKind.PERSONAL;
        }

        public boolean isGroupStatus() {
            return groupStatus || statusKind == StatusMessages.StatusKind.GROUP;
        }

        /** Parsed AI rich response, empty when this is not a rich message. */
        public RichMessage.Parsed richResponse() {
            return RichMessage.parse(message);
        }

        public boolean isRichResponse() {
            return richResponse().isRich();
        }

        public PaymentMessages.PaymentInfoStatus paymentStatus() {
            return PaymentMessages.paymentInfoStatus(paymentInfo);
        }
    }

    public record InteractiveResponse(String kind, String selectedId,
                                      String paramsJson, String displayText) {}

    public record PqContext(AuthCreds creds, KyberPreKeyStore kyberStore) {}

    public static Decoded decode(BinaryNode messageStanza,
                                 JaWaProtocolStore signalStore,
                                 SenderKeyStore senderKeyStore)
            throws DecryptException {
        return decode(messageStanza, signalStore, senderKeyStore, null);
    }

    public static Decoded decode(BinaryNode messageStanza,
                                 JaWaProtocolStore signalStore,
                                 SenderKeyStore senderKeyStore,
                                 PqContext pq)
            throws DecryptException {
        String msgId = messageStanza.attr("id");
        String from = messageStanza.attr("from");
        String participant = messageStanza.attr("participant");
        long timestamp = 0L;
        String tAttr = messageStanza.attr("t");
        if (tAttr != null && !tAttr.isEmpty()) {
            try {
                timestamp = Long.parseLong(tAttr);
            } catch (NumberFormatException ignored) {}
        }
        String senderJidStr = participant != null ? participant : from;
        if (senderJidStr == null) {
            throw new DecryptException("message has no from/participant attr");
        }

        StatusMessages.StatusKind statusKind = StatusMessages.classify(messageStanza);
        boolean personalStatus = statusKind == StatusMessages.StatusKind.PERSONAL;
        boolean isGroup = !personalStatus && participant != null && from != null
            && !from.equals(participant);
        String groupJid = isGroup ? from : null;
        boolean statusSessionScope = StatusMessages.hasStatusSessionScope(messageStanza);

        // sender_pn/participant_pn are unauthenticated stanza attributes here.
        // JaWaClient learns them only after this message decrypts successfully,
        // and IdentityManager rejects conflicts, preventing LID poisoning.

        BinaryNode enc = findEnc(messageStanza);
        if (enc == null) {
            return new Decoded(senderJidStr, groupJid, msgId, null, null, null, null,
                timestamp, null, null, 0, statusKind,
                statusKind == StatusMessages.StatusKind.GROUP, false,
                statusSessionScope, messageStanza.attr("recipient"), null, false);
        }

        String encType = enc.attr("type");
        int retryCount = RetryManager.parseInt(enc.attr("count"), 0);
        byte[] ciphertext = enc.bytesContent();
        if (ciphertext == null || ciphertext.length == 0) {
            throw new DecryptException("empty enc payload (type=" + encType + ")");
        }

        Jid senderJid = Jid.parse(senderJidStr);
        if (senderJid == null) {
            throw new DecryptException("malformed sender JID: " + senderJidStr);
        }
        SignalProtocolAddress senderAddr = SessionBootstrap.addressFor(senderJid);
        // Newer clients split pairwise Status sessions from DM sessions.
        // Namespace only the pairwise ratchet; sender-key identity remains
        // the author address used by skmsg decryption below.
        SignalProtocolAddress pairwiseAddr = statusSessionScope
            ? new SignalProtocolAddress("status:" + senderAddr.getName(),
                senderAddr.getDeviceId())
            : senderAddr;

        byte[] padded;
        boolean pqMessage = false;
        try {
            pqMessage = pq != null && !statusSessionScope
                && ("pkmsg".equals(encType) || "msg".equals(encType))
                && ("pq".equals(enc.attr("session_type"))
                    || (ciphertext.length > 0 && (ciphertext[0] & 0xff) == 0x44));
            if (pqMessage) {
                padded = PqxdhSession.decrypt(signalStore.sessionStorage(), pq.creds(),
                    pq.kyberStore(), preKeyId -> {
                        try {
                            var record = signalStore.loadPreKey(preKeyId);
                            var pair = record.getKeyPair();
                            return new KeyPair25519(pair.getPrivateKey().serialize(),
                                Curve25519.stripType(pair.getPublicKey().serialize()));
                        } catch (Exception e) {
                            return null;
                        }
                    }, senderJid, encType, ciphertext);
            } else {
            padded = switch (encType) {
                case "pkmsg" -> new SessionCipher(signalStore, pairwiseAddr)
                    .decrypt(new PreKeySignalMessage(ciphertext));
                case "msg"   -> new SessionCipher(signalStore, pairwiseAddr)
                    .decrypt(new SignalMessage(ciphertext));
                case "skmsg" -> {
                    String senderKeyChat = personalStatus
                        ? StatusMessages.STATUS_BROADCAST_JID : groupJid;
                    if (senderKeyChat == null) {
                        throw new DecryptException("skmsg without group JID");
                    }
                    SenderKeyName name = new SenderKeyName(senderKeyChat, senderAddr);
                    yield new GroupCipher(senderKeyStore, name).decrypt(ciphertext);
                }
                default      -> throw new DecryptException("unsupported enc type: " + encType);
            };
            }
        } catch (IllegalArgumentException e) {
            throw new DecryptException("PQ decrypt failed for " + senderAddr + ": " + e, e);
        } catch (InvalidVersionException | InvalidMessageException | InvalidKeyException
                | InvalidKeyIdException | NoSessionException | UntrustedIdentityException
                | DuplicateMessageException | LegacyMessageException e) {
            throw new DecryptException("decrypt failed for " + senderAddr + ": " + e, e,
                "skmsg".equals(encType));
        }

        byte[] body = MessageEncoder.unpad(padded);
        Wa.Message message;
        try {
            message = Wa.Message.parseFrom(body);
        } catch (InvalidProtocolBufferException e) {
            throw new DecryptException("invalid Wa.Message proto from " + senderAddr, e);
        }

        if (message.hasSenderKeyDistributionMessage()) {
            processSkdm(message.getSenderKeyDistributionMessage(), senderAddr, senderKeyStore);
        }

        boolean groupStatusPayload = StatusMessages.isGroupStatusPayload(message);
        boolean statusMentionPayload = StatusMessages.isStatusMention(message);
        Unwrapped unwrappedMessage = unwrapWithContext(message);
        message = unwrappedMessage.message();
        String destinationJid = unwrappedMessage.destinationJid();
        if (destinationJid == null) {
            String recipient = messageStanza.attr("recipient");
            if (recipient != null && !recipient.isBlank()
                    && !recipient.equals(senderJidStr)) {
                destinationJid = recipient;
            }
        }

        String text = extractText(message);

        InteractiveResponse interactive = parseInteractive(message);
        LOG.debug("Decoded {} from {}{} (encType={}, pq={}, text={}, interactive={})",
            msgId, senderJidStr,
            groupJid != null ? " in group " + groupJid : "",
            encType, pqMessage, text != null ? "yes" : "no",
            interactive != null ? interactive.kind() + "/" + interactive.selectedId() : "no");
        StatusMessages.StatusKind effectiveKind = statusKind;
        if (effectiveKind == StatusMessages.StatusKind.NONE && groupStatusPayload) {
            effectiveKind = StatusMessages.StatusKind.GROUP;
        }
        return new Decoded(senderJidStr, groupJid, msgId, encType, message, text,
            interactive, timestamp, null, null, retryCount, effectiveKind,
            groupStatusPayload || effectiveKind == StatusMessages.StatusKind.GROUP,
            statusMentionPayload, statusSessionScope, destinationJid, null,
            pqMessage);
    }

    public record Unwrapped(Wa.Message message, String destinationJid) {}

    public static Unwrapped unwrapWithContext(Wa.Message rawMessage) {
        Wa.Message message = rawMessage;
        String destinationJid = null;
        java.util.List<Wa.MessageContextInfo> wrapperContexts =
            new java.util.ArrayList<>();
        boolean unwrapped = true;
        while (unwrapped && message != null) {
            unwrapped = false;
            Wa.Message inner = null;
            if (message.hasEphemeralMessage()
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
            } else if (message.hasDeviceSentMessage()
                    && message.getDeviceSentMessage().hasMessage()) {
                destinationJid = message.getDeviceSentMessage()
                    .getDestinationJid();
                inner = message.getDeviceSentMessage().getMessage();
            } else if (message.hasBotInvokeMessage()
                    && message.getBotInvokeMessage().hasMessage()) {
                inner = message.getBotInvokeMessage().getMessage();
            } else if (message.hasBotForwardedMessage()
                    && message.getBotForwardedMessage().hasMessage()) {
                inner = message.getBotForwardedMessage().getMessage();
            } else if (StatusMessages.isGroupStatusPayload(message)
                    || message.hasStatusMentionMessage()
                    || message.hasGroupStatusMentionMessage()) {
                Wa.Message statusInner =
                    StatusMessages.unwrapStatusWrapper(message);
                if (statusInner != message) inner = statusInner;
            }
            if (inner != null) {
                if (message.hasMessageContextInfo()) {
                    wrapperContexts.add(message.getMessageContextInfo());
                }
                message = inner;
                unwrapped = true;
            }
        }
        return new Unwrapped(mergeWrapperContext(message, wrapperContexts),
            destinationJid != null && destinationJid.isBlank()
                ? null : destinationJid);
    }

    public static Wa.Message mergeWrapperContext(Wa.Message message,
            java.util.List<Wa.MessageContextInfo> wrapperContexts) {
        if (message == null || wrapperContexts == null
                || wrapperContexts.isEmpty()) return message;
        Wa.MessageContextInfo.Builder context = message.hasMessageContextInfo()
            ? message.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder();
        boolean changed = false;
        for (Wa.MessageContextInfo wrapper : wrapperContexts) {
            if (context.getMessageSecret().isEmpty()
                    && !wrapper.getMessageSecret().isEmpty()) {
                context.setMessageSecret(wrapper.getMessageSecret());
                changed = true;
            }
            if (context.getBotMessageSecret().isEmpty()
                    && !wrapper.getBotMessageSecret().isEmpty()) {
                context.setBotMessageSecret(wrapper.getBotMessageSecret());
                changed = true;
            }
            for (Wa.ThreadID thread : wrapper.getThreadIdList()) {
                boolean present = context.getThreadIdList().stream()
                    .anyMatch(existing -> existing.equals(thread));
                if (!present) {
                    context.addThreadId(thread);
                    changed = true;
                }
            }
            if (wrapper.hasBotMetadata()) {
                if (!context.hasBotMetadata()) {
                    context.setBotMetadata(wrapper.getBotMetadata());
                    changed = true;
                } else {
                    Wa.BotMetadata.Builder metadata =
                        context.getBotMetadata().toBuilder();
                    boolean metadataChanged = false;
                    if (!metadata.hasBotThreadInfo()
                            && wrapper.getBotMetadata().hasBotThreadInfo()) {
                        metadata.setBotThreadInfo(
                            wrapper.getBotMetadata().getBotThreadInfo());
                        metadataChanged = true;
                    }
                    if (!metadata.hasPersonaId()
                            && wrapper.getBotMetadata().hasPersonaId()) {
                        metadata.setPersonaId(
                            wrapper.getBotMetadata().getPersonaId());
                        metadataChanged = true;
                    }
                    if (metadataChanged) {
                        context.setBotMetadata(metadata);
                        changed = true;
                    }
                }
            }
        }
        return changed
            ? message.toBuilder().setMessageContextInfo(context).build()
            : message;
    }

    /** Extracts plain text from a message, unwrapping common containers. */
    public static String extractText(Wa.Message message) {
        if (message == null) return null;
        String rich = RichMessage.plainText(message);
        if (rich != null) return rich;
        String payment = PaymentMessages.plainText(message);
        if (payment != null) return payment;
        String interactive = InteractiveMessages.plainText(message);
        if (interactive != null) return interactive;
        Wa.Message associated = id.jawa.feature.media.MediaMessages.unwrapAssociated(message);
        if (associated.hasAlbumMessage()) {
            var album = associated.getAlbumMessage();
            return "[Album " + album.getExpectedImageCount() + " image, "
                + album.getExpectedVideoCount() + " video]";
        }
        if (associated.hasStickerPackMessage()) {
            var pack = associated.getStickerPackMessage();
            return "[Sticker pack " + pack.getName() + "]";
        }
        if (associated.hasStickerMessage()
                && associated.getStickerMessage().hasAudioMessage()) {
            return "[Sticker with sound]";
        }
        Wa.Message inner = MessageSecretManager.unwrap(associated);
        String innerRich = RichMessage.plainText(inner);
        if (innerRich != null) return innerRich;
        String innerPayment = PaymentMessages.plainText(inner);
        return innerPayment != null ? innerPayment
            : InteractiveMessages.plainText(inner);
    }

    /**
     * Converts a {@link Wa.WebMessageInfo} recovered from the primary phone
     * (placeholder resend) into a {@link Decoded} message.
     */
    public static java.util.Optional<Decoded> fromWebMessageInfo(
            Wa.WebMessageInfo info, String unavailableRequestId) {
        if (info == null || !info.hasKey() || !info.hasMessage()) {
            return java.util.Optional.empty();
        }
        Wa.MessageKey key = info.getKey();
        String remote = key.hasRemoteJid() ? key.getRemoteJid() : null;
        String id = key.hasId() ? key.getId() : null;
        if (remote == null || id == null) return java.util.Optional.empty();
        boolean personalStatus = StatusMessages.STATUS_BROADCAST_JID.equals(remote);
        boolean group = remote.endsWith("@g.us");
        String participant = key.hasParticipant() ? key.getParticipant()
            : (info.hasParticipant() ? info.getParticipant() : null);
        String sender = (group || personalStatus) && participant != null
            ? participant : remote;
        Wa.Message rawMessage = info.getMessage();
        boolean groupStatusPayload = StatusMessages.isGroupStatusPayload(rawMessage);
        boolean statusMentionPayload = StatusMessages.isStatusMention(rawMessage);
        Wa.Message message = StatusMessages.unwrapStatusWrapper(rawMessage);
        long timestamp = info.hasMessageTimestamp() ? info.getMessageTimestamp() : 0L;
        StatusMessages.StatusKind kind = personalStatus
            ? StatusMessages.StatusKind.PERSONAL
            : groupStatusPayload ? StatusMessages.StatusKind.GROUP
            : StatusMessages.StatusKind.NONE;
        return java.util.Optional.of(new Decoded(sender, group ? remote : null, id,
            null, message, extractText(message), parseInteractive(
                MessageSecretManager.unwrap(message)), timestamp, null,
            unavailableRequestId, 0, kind, groupStatusPayload,
            statusMentionPayload, false,
            key.getFromMe() ? remote : null,
            info.hasPaymentInfo() ? info.getPaymentInfo()
                : info.hasQuotedPaymentInfo() ? info.getQuotedPaymentInfo() : null,
            false));
    }

    private static InteractiveResponse parseInteractive(Wa.Message message) {
        if (message.hasButtonsResponseMessage()) {
            var b = message.getButtonsResponseMessage();
            return new InteractiveResponse("buttons",
                b.getSelectedButtonId(), null, b.getSelectedDisplayText());
        }
        if (message.hasListResponseMessage()) {
            var l = message.getListResponseMessage();
            String rowId = l.hasSingleSelectReply() ? l.getSingleSelectReply().getSelectedRowId() : "";
            return new InteractiveResponse("list", rowId, null, l.getTitle());
        }
        if (message.hasInteractiveResponseMessage()) {
            var ir = message.getInteractiveResponseMessage();
            String name = ir.hasNativeFlowResponseMessage() ? ir.getNativeFlowResponseMessage().getName() : "";
            String params = ir.hasNativeFlowResponseMessage() ? ir.getNativeFlowResponseMessage().getParamsJson() : null;
            String body = ir.hasBody() ? ir.getBody().getText() : null;

            String selectedId = null;
            if (params != null) {
                var matcher = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(params);
                if (matcher.find()) {
                    selectedId = matcher.group(1);
                }
            }
            if (selectedId == null) {
                selectedId = name;
            }

            return new InteractiveResponse("native_flow", selectedId, params, body);
        }
        if (message.hasTemplateButtonReplyMessage()) {
            var t = message.getTemplateButtonReplyMessage();
            return new InteractiveResponse("template",
                t.getSelectedId(), null, t.getSelectedDisplayText());
        }
        return null;
    }

    private static void processSkdm(Wa.Message.SenderKeyDistributionMessage proto,
                                    SignalProtocolAddress senderAddr,
                                    SenderKeyStore senderKeyStore) {
        String groupId = proto.getGroupId();
        byte[] axoBytes = proto.getAxolotlSenderKeyDistributionMessage().toByteArray();
        if (groupId.isEmpty() || axoBytes.length == 0) {
            LOG.warn("Skipping malformed SKDM (groupId='{}', axoBytes={}B)", groupId, axoBytes.length);
            return;
        }
        try {
            SenderKeyDistributionMessage skdm = new SenderKeyDistributionMessage(axoBytes);
            SenderKeyName name = new SenderKeyName(groupId, senderAddr);
            new GroupSessionBuilder(senderKeyStore).process(name, skdm);
            LOG.debug("Processed SKDM from {} for group {}", senderAddr, groupId);
        } catch (LegacyMessageException | InvalidMessageException e) {
            LOG.warn("Invalid SKDM from {} for group {}: {}", senderAddr, groupId, e.toString());
        }
    }

    private static BinaryNode findEnc(BinaryNode stanza) {
        for (BinaryNode child : stanza.childrenList()) {
            if (!"enc".equals(child.tag())) continue;
            String type = child.attr("type");
            if ("msg".equals(type) || "pkmsg".equals(type) || "skmsg".equals(type)) return child;
        }
        return null;
    }

    public static final class DecryptException extends Exception {
        private final boolean senderKeyMissing;

        public DecryptException(String message) { this(message, null, false); }
        public DecryptException(String message, Throwable cause) {
            this(message, cause, false);
        }
        public DecryptException(String message, Throwable cause,
                                boolean senderKeyMissing) {
            super(message, cause);
            this.senderKeyMissing = senderKeyMissing;
        }

        /** True when a group sender-key message could not be decrypted. */
        public boolean senderKeyMissing() { return senderKeyMissing; }
    }
}
