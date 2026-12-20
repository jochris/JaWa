package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.Sha256;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * AES-GCM encryption for add-ons keyed by a parent message secret.
 *
 * <p>Key derivation matches WhatsApp Web / whatsmeow: HKDF-SHA256 with zero
 * salt and info {@code origMsgId || origSenderJid || modifierJid || useCase}.
 * Poll votes and event responses additionally bind
 * {@code origMsgId || 0x00 || modifierJid} as GCM additional data; the other
 * use cases use no additional data. JIDs must be bare (no device part).</p>
 */
public final class MessageSecretCrypto {

    public enum UseCase {
        POLL_VOTE("Poll Vote", true),
        ENC_REACTION("Enc Reaction", false),
        ENC_COMMENT("Enc Comment", false),
        EVENT_RESPONSE("Event Response", true),
        EVENT_EDIT("Event Edit", false),
        MESSAGE_EDIT("Message Edit", false),
        POLL_EDIT("Poll Edit", false),
        POLL_ADD_OPTION("Poll Add Option", false),
        REPORT_TOKEN("Report Token", false);

        private final String label;
        private final boolean aad;

        UseCase(String label, boolean aad) {
            this.label = label;
            this.aad = aad;
        }

        public String label() { return label; }
    }

    public record Encrypted(byte[] encPayload, byte[] encIv) {
        public Encrypted {
            encPayload = encPayload == null ? new byte[0]
                : java.util.Arrays.copyOf(encPayload, encPayload.length);
            encIv = encIv == null ? new byte[0]
                : java.util.Arrays.copyOf(encIv, encIv.length);
        }

        @Override public byte[] encPayload() {
            return java.util.Arrays.copyOf(encPayload, encPayload.length);
        }

        @Override public byte[] encIv() {
            return java.util.Arrays.copyOf(encIv, encIv.length);
        }
    }

    private MessageSecretCrypto() {}

    public static Encrypted encrypt(UseCase useCase, byte[] messageSecret,
                                    String origMsgId, String origSenderJid,
                                    String modifierJid, byte[] plaintext) {
        byte[] iv = Bytes.random(12);
        byte[] key = deriveKey(useCase, messageSecret, origMsgId,
            origSenderJid, modifierJid);
        byte[] ciphertext = AesGcm.encrypt(key, iv, plaintext,
            additionalData(useCase, origMsgId, modifierJid));
        return new Encrypted(ciphertext, iv);
    }

    public static byte[] decrypt(UseCase useCase, byte[] messageSecret,
                                 String origMsgId, String origSenderJid,
                                 String modifierJid,
                                 byte[] encPayload, byte[] encIv) {
        if (encIv == null || encIv.length != 12) {
            throw new IllegalArgumentException("encIv must be 12 bytes");
        }
        byte[] key = deriveKey(useCase, messageSecret, origMsgId,
            origSenderJid, modifierJid);
        return AesGcm.decrypt(key, encIv, encPayload,
            additionalData(useCase, origMsgId, modifierJid));
    }

    private static byte[] deriveKey(UseCase useCase, byte[] messageSecret,
                                    String origMsgId, String origSenderJid,
                                    String modifierJid) {
        if (messageSecret == null || messageSecret.length != 32) {
            throw new IllegalArgumentException("messageSecret must be 32 bytes");
        }
        byte[] info = Bytes.concat(
            utf8(origMsgId), utf8(origSenderJid), utf8(modifierJid),
            utf8(useCase.label));
        return Hkdf.derive(messageSecret, new byte[0], info, 32);
    }

    private static byte[] additionalData(UseCase useCase, String origMsgId,
                                         String modifierJid) {
        if (!useCase.aad) return null;
        return Bytes.concat(utf8(origMsgId), new byte[]{0}, utf8(modifierJid));
    }

    private static byte[] utf8(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }

    // ---- Poll votes -------------------------------------------------------

    public static List<byte[]> hashPollOptions(List<String> optionNames) {
        List<byte[]> hashes = new ArrayList<>();
        for (String name : optionNames) {
            hashes.add(Sha256.hash(name.getBytes(StandardCharsets.UTF_8)));
        }
        return hashes;
    }

    /** Resolves selected option hashes back to names, dropping unknown hashes. */
    public static List<String> resolvePollOptions(List<byte[]> selectedHashes,
                                                  List<String> optionNames) {
        List<String> picked = new ArrayList<>();
        if (optionNames == null) return picked;
        for (byte[] hash : selectedHashes) {
            for (String name : optionNames) {
                if (java.util.Arrays.equals(hash,
                        Sha256.hash(name.getBytes(StandardCharsets.UTF_8)))) {
                    picked.add(name);
                    break;
                }
            }
        }
        return picked;
    }

    public static Wa.Message.PollVoteMessage decryptPollVote(
            byte[] messageSecret, String pollMsgId, String pollSenderJid,
            String voterJid, byte[] encPayload, byte[] encIv) {
        byte[] plaintext = decrypt(UseCase.POLL_VOTE, messageSecret, pollMsgId,
            pollSenderJid, voterJid, encPayload, encIv);
        try {
            return Wa.Message.PollVoteMessage.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("invalid PollVoteMessage proto", e);
        }
    }

    public static Encrypted encryptPollVote(
            byte[] messageSecret, String pollMsgId, String pollSenderJid,
            String voterJid, List<String> selectedOptionNames) {
        Wa.Message.PollVoteMessage.Builder vote =
            Wa.Message.PollVoteMessage.newBuilder();
        for (byte[] hash : hashPollOptions(selectedOptionNames)) {
            vote.addSelectedOptions(ByteString.copyFrom(hash));
        }
        return encrypt(UseCase.POLL_VOTE, messageSecret, pollMsgId,
            pollSenderJid, voterJid, vote.build().toByteArray());
    }

    // ---- Proto add-ons ----------------------------------------------------

    public static Wa.Message.ReactionMessage decryptReaction(
            byte[] messageSecret, String origMsgId, String origSenderJid,
            String modifierJid, Wa.Message.EncReactionMessage enc) {
        byte[] plaintext = decrypt(UseCase.ENC_REACTION, messageSecret, origMsgId,
            origSenderJid, modifierJid,
            enc.getEncPayload().toByteArray(), enc.getEncIv().toByteArray());
        try {
            return Wa.Message.ReactionMessage.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("invalid ReactionMessage proto", e);
        }
    }

    public static Wa.Message decryptComment(
            byte[] messageSecret, String origMsgId, String origSenderJid,
            String modifierJid, Wa.Message.EncCommentMessage enc) {
        byte[] plaintext = decrypt(UseCase.ENC_COMMENT, messageSecret, origMsgId,
            origSenderJid, modifierJid,
            enc.getEncPayload().toByteArray(), enc.getEncIv().toByteArray());
        return parseMessage(plaintext, "comment");
    }

    public static Wa.Message.EventResponseMessage decryptEventResponse(
            byte[] messageSecret, String origMsgId, String origSenderJid,
            String modifierJid, Wa.Message.EncEventResponseMessage enc) {
        byte[] plaintext = decrypt(UseCase.EVENT_RESPONSE, messageSecret, origMsgId,
            origSenderJid, modifierJid,
            enc.getEncPayload().toByteArray(), enc.getEncIv().toByteArray());
        try {
            return Wa.Message.EventResponseMessage.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("invalid EventResponseMessage proto", e);
        }
    }

    /** Use case for a secret-encrypted message, or null when unsupported. */
    public static UseCase useCaseFor(Wa.Message.SecretEncryptedMessage enc) {
        return switch (enc.getSecretEncType()) {
            case EVENT_EDIT -> UseCase.EVENT_EDIT;
            case MESSAGE_EDIT -> UseCase.MESSAGE_EDIT;
            default -> null;
        };
    }

    public static Wa.Message decryptSecretEncrypted(
            byte[] messageSecret, String origMsgId, String origSenderJid,
            String modifierJid, Wa.Message.SecretEncryptedMessage enc) {
        UseCase useCase = useCaseFor(enc);
        if (useCase == null) {
            throw new IllegalArgumentException(
                "unsupported secretEncType: " + enc.getSecretEncType());
        }
        byte[] plaintext = decrypt(useCase, messageSecret, origMsgId,
            origSenderJid, modifierJid,
            enc.getEncPayload().toByteArray(), enc.getEncIv().toByteArray());
        return parseMessage(plaintext, "secret-encrypted");
    }

    private static Wa.Message parseMessage(byte[] plaintext, String what) {
        try {
            return Wa.Message.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("invalid " + what + " Message proto", e);
        }
    }
}
