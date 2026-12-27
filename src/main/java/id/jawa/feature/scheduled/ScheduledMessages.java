package id.jawa.feature.scheduled;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ScheduledMessages {

    public record Prepared(Wa.Message wrapped, String revealKeyId,
                           byte[] revealKey, byte[] messageSecret) {}

    public record Meta(long scheduledTimestamp, String revealKeyId,
                       byte[] revealKey) {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private ScheduledMessages() {}

    public static String unschedulableReason(Wa.Message message) {
        if (message == null) return "the message is empty";
        if (message.hasViewOnceMessage() || message.hasViewOnceMessageV2()
                || message.hasViewOnceMessageV2Extension()) {
            return "view once media cannot be scheduled";
        }
        if (message.hasConversation()) {
            return message.getConversation().isBlank()
                ? "scheduled text cannot be empty" : null;
        }
        if (message.hasExtendedTextMessage()) {
            return message.getExtendedTextMessage().getText().isBlank()
                ? "scheduled text cannot be empty" : null;
        }
        if (message.hasImageMessage() || message.hasVideoMessage()) return null;
        return "only text, one image or one video can be scheduled";
    }

    public static Prepared encrypt(Wa.Message message) {
        String reason = unschedulableReason(message);
        if (reason != null) throw new IllegalArgumentException(reason);
        byte[] revealKey = random(32);
        String revealKeyId = UUID.randomUUID().toString();
        byte[] messageSecret = message.hasMessageContextInfo()
                && message.getMessageContextInfo().hasMessageSecret()
                && message.getMessageContextInfo().getMessageSecret().size() > 0
            ? message.getMessageContextInfo().getMessageSecret().toByteArray()
            : random(32);
        Wa.MessageContextInfo context = (message.hasMessageContextInfo()
            ? message.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder())
            .setMessageSecret(ByteString.copyFrom(messageSecret))
            .build();
        Wa.Message inner = message.toBuilder()
            .setMessageContextInfo(context)
            .build();
        byte[] encIv = random(12);
        byte[] encPayload = crypt(Cipher.ENCRYPT_MODE, revealKey, encIv,
            inner.toByteArray());
        Wa.Message wrapped = Wa.Message.newBuilder()
            .setConditionalRevealMessage(
                Wa.Message.ConditionalRevealMessage.newBuilder()
                    .setEncPayload(ByteString.copyFrom(encPayload))
                    .setEncIv(ByteString.copyFrom(encIv))
                    .setConditionalRevealMessageType(
                        Wa.Message.ConditionalRevealMessage
                            .ConditionalRevealMessageType.SCHEDULED_MESSAGE)
                    .setRevealKeyId(revealKeyId))
            .setMessageContextInfo(context)
            .build();
        return new Prepared(wrapped, revealKeyId, revealKey, messageSecret);
    }

    public static Wa.Message decrypt(
            Wa.Message.ConditionalRevealMessage scheduled, byte[] revealKey,
            byte[] outerMessageSecret) {
        if (scheduled == null || !scheduled.hasEncIv()
                || !scheduled.hasEncPayload()) {
            throw new IllegalArgumentException(
                "conditional reveal message is missing encIv or encPayload");
        }
        if (revealKey == null || revealKey.length != 32) {
            throw new IllegalArgumentException("invalid reveal key length "
                + (revealKey == null ? 0 : revealKey.length));
        }
        if (scheduled.getEncIv().size() != 12) {
            throw new IllegalArgumentException("invalid conditional reveal IV length "
                + scheduled.getEncIv().size());
        }
        byte[] plaintext = crypt(Cipher.DECRYPT_MODE, revealKey,
            scheduled.getEncIv().toByteArray(),
            scheduled.getEncPayload().toByteArray());
        Wa.Message inner;
        try {
            inner = Wa.Message.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("scheduled message decode failed", e);
        }
        if (inner.hasAssociatedChildMessage()
                && inner.getAssociatedChildMessage().hasMessage()) {
            Wa.Message.Builder child = inner.getAssociatedChildMessage()
                .getMessage().toBuilder();
            if (inner.hasMessageContextInfo()) {
                child.setMessageContextInfo(inner.getMessageContextInfo());
            }
            inner = child.build();
        }
        if (outerMessageSecret != null && outerMessageSecret.length > 0
                && !(inner.hasMessageContextInfo()
                    && inner.getMessageContextInfo().hasMessageSecret()
                    && inner.getMessageContextInfo().getMessageSecret().size() > 0)) {
            Wa.MessageContextInfo context = (inner.hasMessageContextInfo()
                ? inner.getMessageContextInfo().toBuilder()
                : Wa.MessageContextInfo.newBuilder())
                .setMessageSecret(ByteString.copyFrom(outerMessageSecret))
                .build();
            inner = inner.toBuilder().setMessageContextInfo(context).build();
        }
        return inner;
    }

    public static BinaryNode metaNode(String revealKeyId,
                                      long scheduledTimestamp,
                                      byte[] revealKey) {
        BinaryNode key = revealKey == null
            ? new BinaryNode("key", Map.of("rkid", revealKeyId), null)
            : new BinaryNode("key", Map.of("rkid", revealKeyId), revealKey);
        Map<String, String> attrs = revealKey == null
            ? Map.of("type", "scheduled_message")
            : Map.of("type", "scheduled_message",
                "st", String.valueOf(scheduledTimestamp));
        return new BinaryNode("meta", attrs, List.of(key));
    }

    public static Meta parseMeta(BinaryNode stanza) {
        if (stanza == null) return null;
        for (BinaryNode meta : stanza.children("meta")) {
            if (!"scheduled_message".equals(meta.attr("type"))) continue;
            BinaryNode key = meta.child("key");
            String revealKeyId = key == null ? null : key.attr("rkid");
            if (revealKeyId == null || revealKeyId.isBlank()) return null;
            long timestamp = 0;
            try {
                timestamp = Long.parseLong(meta.attr("st", "0"));
            } catch (NumberFormatException ignored) {
            }
            byte[] revealKey = key.content() instanceof byte[] bytes
                    && bytes.length == 32 ? bytes : null;
            return new Meta(timestamp > 0 ? timestamp : 0, revealKeyId, revealKey);
        }
        return null;
    }

    public static byte[] decodeRevealKey(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            byte[] key = Base64.getUrlDecoder().decode(encoded);
            return key.length == 32 ? key : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static byte[] crypt(int mode, byte[] key, byte[] iv, byte[] input) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("scheduled message crypto failed", e);
        }
    }
}
