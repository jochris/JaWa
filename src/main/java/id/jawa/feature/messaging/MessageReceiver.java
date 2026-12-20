package id.jawa.feature.messaging;


import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.feature.bot.RichMessage;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.proto.Wa;
import id.jawa.domain.model.Jid;
import id.jawa.feature.signal.JaWaProtocolStore;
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
                          String unavailableRequestId, int retryCount) {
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
        public Decoded withAddon(DecryptedAddon decryptedAddon) {
            String addonText = text;
            if (decryptedAddon != null && decryptedAddon.message() != null) {
                String extracted = RichMessage.plainText(decryptedAddon.message());
                if (extracted != null) addonText = extracted;
            }
            return new Decoded(senderJid, groupJid, msgId, encType, message,
                addonText, interactive, timestamp, decryptedAddon,
                unavailableRequestId, retryCount);
        }

        /** Chat JID this message belongs to (group or DM sender). */
        public String chatJid() {
            return groupJid != null ? groupJid : senderJid;
        }

        /** Parsed AI rich response, empty when this is not a rich message. */
        public RichMessage.Parsed richResponse() {
            return RichMessage.parse(message);
        }

        public boolean isRichResponse() {
            return richResponse().isRich();
        }
    }

    public record InteractiveResponse(String kind, String selectedId,
                                      String paramsJson, String displayText) {}

    public static Decoded decode(BinaryNode messageStanza,
                                 JaWaProtocolStore signalStore,
                                 SenderKeyStore senderKeyStore)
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

        boolean isGroup = participant != null && from != null && !from.equals(participant);
        String groupJid = isGroup ? from : null;

        // sender_pn/participant_pn are unauthenticated stanza attributes here.
        // JaWaClient learns them only after this message decrypts successfully,
        // and IdentityManager rejects conflicts, preventing LID poisoning.

        BinaryNode enc = findEnc(messageStanza);
        if (enc == null) {
            return new Decoded(senderJidStr, groupJid, msgId, null, null, null, null, timestamp);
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

        byte[] padded;
        try {
            padded = switch (encType) {
                case "pkmsg" -> new SessionCipher(signalStore, senderAddr)
                    .decrypt(new PreKeySignalMessage(ciphertext));
                case "msg"   -> new SessionCipher(signalStore, senderAddr)
                    .decrypt(new SignalMessage(ciphertext));
                case "skmsg" -> {
                    if (groupJid == null) {
                        throw new DecryptException("skmsg without group JID");
                    }
                    SenderKeyName name = new SenderKeyName(groupJid, senderAddr);
                    yield new GroupCipher(senderKeyStore, name).decrypt(ciphertext);
                }
                default      -> throw new DecryptException("unsupported enc type: " + encType);
            };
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

        boolean unwrapped = true;
        while (unwrapped) {
            unwrapped = false;
            if (message.hasEphemeralMessage() && message.getEphemeralMessage().hasMessage()) {
                message = message.getEphemeralMessage().getMessage();
                unwrapped = true;
            } else if (message.hasViewOnceMessage() && message.getViewOnceMessage().hasMessage()) {
                message = message.getViewOnceMessage().getMessage();
                unwrapped = true;
            } else if (message.hasViewOnceMessageV2() && message.getViewOnceMessageV2().hasMessage()) {
                message = message.getViewOnceMessageV2().getMessage();
                unwrapped = true;
            } else if (message.hasDocumentWithCaptionMessage() && message.getDocumentWithCaptionMessage().hasMessage()) {
                message = message.getDocumentWithCaptionMessage().getMessage();
                unwrapped = true;
            } else if (message.hasDeviceSentMessage() && message.getDeviceSentMessage().hasMessage()) {
                message = message.getDeviceSentMessage().getMessage();
                unwrapped = true;
            } else if (message.hasBotInvokeMessage() && message.getBotInvokeMessage().hasMessage()) {
                message = message.getBotInvokeMessage().getMessage();
                unwrapped = true;
            } else if (message.hasBotForwardedMessage() && message.getBotForwardedMessage().hasMessage()) {
                message = message.getBotForwardedMessage().getMessage();
                unwrapped = true;
            } else if (message.hasEditedMessage() && message.getEditedMessage().hasMessage()) {
                // Keep the editedMessage wrapper: its inner protocol message
                // carries the edit target. Only unwrap for text extraction
                // would lose that, so stop here.
                unwrapped = false;
            }
        }

        String text = RichMessage.plainText(message);

        InteractiveResponse interactive = parseInteractive(message);
        LOG.debug("Decoded {} from {}{} (encType={}, text={}, interactive={})",
            msgId, senderJidStr,
            groupJid != null ? " in group " + groupJid : "",
            encType, text != null ? "yes" : "no",
            interactive != null ? interactive.kind() + "/" + interactive.selectedId() : "no");
        return new Decoded(senderJidStr, groupJid, msgId, encType, message, text,
            interactive, timestamp, null, null, retryCount);
    }

    /** Extracts plain text from a message, unwrapping common containers. */
    public static String extractText(Wa.Message message) {
        if (message == null) return null;
        String rich = RichMessage.plainText(message);
        if (rich != null) return rich;
        Wa.Message inner = MessageSecretManager.unwrap(message);
        return RichMessage.plainText(inner);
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
        boolean group = remote.endsWith("@g.us");
        String participant = key.hasParticipant() ? key.getParticipant()
            : (info.hasParticipant() ? info.getParticipant() : null);
        String sender = group && participant != null ? participant : remote;
        Wa.Message message = info.getMessage();
        long timestamp = info.hasMessageTimestamp() ? info.getMessageTimestamp() : 0L;
        return java.util.Optional.of(new Decoded(sender, group ? remote : null, id,
            null, message, extractText(message), parseInteractive(
                MessageSecretManager.unwrap(message)), timestamp, null,
            unavailableRequestId, 0));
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
