package id.jawa.feature.bot;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Hkdf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Meta AI / bot wire protocol: direct prompts, inline group invocation,
 * {@code msmsg} reply decryption, and streaming chunk assembly.
 *
 * <p>Direct prompts are ordinary Signal DMs to the {@code @bot} JID whose
 * protobuf carries a random 32-byte {@code messageSecret} and the bot
 * persona. Replies arrive as {@code <enc type="msmsg">} holding a
 * {@code MessageSecretMessage} AES-256-GCM encrypted under a key derived
 * from that secret (HKDF info {@code "Bot Message"}, then
 * {@code keyId || promptSender || botSender}).</p>
 */
public final class BotMessages {

    public static final String META_AI_JID = "867051314767696@bot";
    public static final String META_AI_PERSONA = "867051314767696$760019659443059";
    public static final String LEGACY_META_AI_JID = "13135550002@s.whatsapp.net";

    private BotMessages() {}

    public static boolean isBotJid(String jid) {
        return jid != null && jid.endsWith("@bot");
    }

    public static String resolveBotJid(String jid, String personaId) {
        if (isBotJid(jid)) return bare(jid);
        if (LEGACY_META_AI_JID.equals(bare(jid))) return META_AI_JID;
        if (personaId != null) {
            int split = personaId.indexOf('$');
            String user = split > 0 ? personaId.substring(0, split) : personaId;
            if (!user.isBlank() && user.chars().allMatch(Character::isDigit)) {
                return user + "@bot";
            }
        }
        return jid;
    }

    /** Bare (non-device) form of a JID. */
    public static String bare(String jid) {
        if (jid == null) return null;
        int colon = jid.indexOf(':');
        int at = jid.indexOf('@');
        if (colon > 0 && at > colon) return jid.substring(0, colon) + jid.substring(at);
        return jid;
    }

    // ---- Prompt construction ----------------------------------------------

    /**
     * Direct bot prompt: extended text plus message secret and persona.
     * The caller must persist the secret under the prompt message ID so the
     * {@code msmsg} reply can be decrypted.
     */
    public static Wa.Message directPrompt(String text, String personaId,
                                          byte[] messageSecret) {
        return withBotContext(
            Wa.Message.newBuilder()
                .setExtendedTextMessage(Wa.Message.ExtendedTextMessage.newBuilder()
                    .setText(text == null ? "" : text))
                .build(),
            personaId, messageSecret, null);
    }

    /** Stamps bot persona + message secret onto any prompt message. */
    public static Wa.Message withBotContext(Wa.Message message, String personaId,
                                            byte[] messageSecret,
                                            byte[] botMessageSecret) {
        Wa.MessageContextInfo.Builder context = message.hasMessageContextInfo()
            ? message.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder();
        if (messageSecret != null) {
            context.setMessageSecret(ByteString.copyFrom(messageSecret));
        }
        if (botMessageSecret != null) {
            context.setBotMessageSecret(ByteString.copyFrom(botMessageSecret));
        }
        Wa.BotMetadata.Builder metadata = context.hasBotMetadata()
            ? context.getBotMetadata().toBuilder()
            : Wa.BotMetadata.newBuilder();
        if (personaId != null && !personaId.isBlank()) {
            metadata.setPersonaId(personaId);
        }
        if (!metadata.hasCapabilityMetadata()) {
            Wa.BotCapabilityMetadata.Builder capabilities =
                Wa.BotCapabilityMetadata.newBuilder();
            for (Wa.BotCapabilityMetadata.BotCapabilityType capability : List.of(
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_HEADING,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_NESTED_LIST,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_TABLE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_CODE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_STRUCTURED_RESPONSE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_SUB_HEADING,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_INLINE_IMAGE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_LATEX,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_INLINE_REELS,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_LATEX_INLINE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_UNIFIED_RESPONSE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_SOURCES_IN_MESSAGE,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_UNIFIED_TEXT_COMPONENT,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_UNIFIED_SOURCES,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_UNIFIED_DOMAIN_CITATIONS,
                    Wa.BotCapabilityMetadata.BotCapabilityType.RICH_RESPONSE_UR_INLINE_REELS_ENABLED)) {
                capabilities.addCapabilities(capability);
            }
            metadata.setCapabilityMetadata(capabilities);
        }
        context.setBotMetadata(metadata);
        return message.toBuilder().setMessageContextInfo(context).build();
    }

    public static Wa.Message withBotThread(Wa.Message message, String botJid,
                                           String threadId) {
        Wa.MessageContextInfo.Builder context = message.hasMessageContextInfo()
            ? message.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder();
        context.clearThreadId();
        context.addThreadId(Wa.ThreadID.newBuilder()
            .setThreadType(Wa.ThreadID.ThreadType.AI_THREAD)
            .setThreadKey(Wa.MessageKey.newBuilder()
                .setRemoteJid(botJid)
                .setFromMe(true)
                .setId(threadId)));
        Wa.BotMetadata.Builder metadata = context.hasBotMetadata()
            ? context.getBotMetadata().toBuilder()
            : Wa.BotMetadata.newBuilder();
        metadata.setBotThreadInfo(Wa.AIThreadInfo.newBuilder()
            .setClientInfo(Wa.AIThreadInfo.AIThreadClientInfo.newBuilder()
                .setType(Wa.AIThreadInfo.AIThreadClientInfo.AIThreadType.DEFAULT)));
        context.setBotMetadata(metadata);
        return message.toBuilder().setMessageContextInfo(context).build();
    }

    /**
     * Inline group invocation pair: the group-visible message (botInvoke
     * wrapper, raw secret) and the bot sidecar copy (botInvoke wrapper,
     * HKDF-derived botMessageSecret instead of the raw secret).
     */
    public record InlinePrompt(Wa.Message groupMessage, Wa.Message sidecarMessage) {}

    public static InlinePrompt inlinePrompt(String text, String botJid,
                                            String personaId, byte[] messageSecret) {
        Wa.Message.ExtendedTextMessage.Builder extended =
            Wa.Message.ExtendedTextMessage.newBuilder()
                .setText(text == null ? "" : text)
                .setContextInfo(Wa.ContextInfo.newBuilder().addMentionedJid(botJid));
        Wa.Message inner = withBotContext(
            Wa.Message.newBuilder().setExtendedTextMessage(extended).build(),
            personaId, null, null);
        Wa.Message invoke = Wa.Message.newBuilder()
            .setBotInvokeMessage(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(inner))
            .build();
        Wa.Message group = withBotContext(invoke, personaId, messageSecret, null);
        Wa.Message sidecar = withBotContext(invoke, personaId, null,
            botMessageSecret(messageSecret));
        return new InlinePrompt(group, sidecar);
    }

    /** HKDF(messageSecret, info="Bot Message") — the sidecar/msmsg base key. */
    public static byte[] botMessageSecret(byte[] messageSecret) {
        return Hkdf.derive(messageSecret, new byte[0],
            "Bot Message".getBytes(StandardCharsets.UTF_8), 32);
    }

    // ---- msmsg crypto ------------------------------------------------------

    /**
     * Encrypts a bot reply chunk the way the server does. Exposed for
     * tests and for clients relaying bot-style answers.
     */
    public static Wa.MessageSecretMessage encryptMsmsg(
            byte[] messageSecret, String keyMessageId, String promptSenderJid,
            String botSenderJid, Wa.Message plaintext) {
        byte[] iv = Bytes.random(12);
        byte[] key = msmsgKey(messageSecret, keyMessageId, promptSenderJid,
            botSenderJid);
        byte[] ciphertext = AesGcm.encrypt(key, iv, plaintext.toByteArray(),
            msmsgAad(keyMessageId, botSenderJid));
        return Wa.MessageSecretMessage.newBuilder()
            .setVersion(1)
            .setEncIv(ByteString.copyFrom(iv))
            .setEncPayload(ByteString.copyFrom(ciphertext))
            .build();
    }

    public static Wa.Message decryptMsmsg(
            byte[] messageSecret, String keyMessageId, String promptSenderJid,
            String botSenderJid, Wa.MessageSecretMessage envelope) {
        byte[] key = msmsgKey(messageSecret, keyMessageId, promptSenderJid,
            botSenderJid);
        byte[] plaintext = AesGcm.decrypt(key,
            envelope.getEncIv().toByteArray(),
            envelope.getEncPayload().toByteArray(),
            msmsgAad(keyMessageId, botSenderJid));
        try {
            return Wa.Message.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException first) {
            try {
                return Wa.Message.parseFrom(MessageEncoder.unpad(plaintext));
            } catch (RuntimeException | InvalidProtocolBufferException second) {
                throw new IllegalStateException(
                    "invalid msmsg Message proto", second);
            }
        }
    }

    private static byte[] msmsgKey(byte[] messageSecret, String keyMessageId,
                                   String promptSenderJid, String botSenderJid) {
        byte[] info = Bytes.concat(
            utf8(keyMessageId), utf8(bare(promptSenderJid)),
            utf8(bare(botSenderJid)));
        return Hkdf.derive(botMessageSecret(messageSecret), new byte[0], info, 32);
    }

    private static byte[] msmsgAad(String keyMessageId, String botSenderJid) {
        return Bytes.concat(utf8(keyMessageId), new byte[]{0},
            utf8(bare(botSenderJid)));
    }

    private static byte[] utf8(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }

    // ---- Streaming chunks --------------------------------------------------

    public enum EditType { FIRST, INNER, LAST, FULL, UNKNOWN }

    /**
     * One decrypted bot streaming chunk. {@code assembledText} is the best
     * current full answer (snapshot edits replace, deltas append);
     * {@code finalChunk} is true on {@code last}/{@code full}.
     */
    public record Chunk(String chatJid, String botJid, String promptMessageId,
                        String promptSenderJid, String chunkMessageId,
                        String firstChunkMessageId, EditType editType,
                        Wa.Message message, String text, String assembledText,
                        RichMessage.Parsed rich, long senderTimestampMs,
                        boolean finalChunk) {}

    /** Parsed {@code <bot>}/{@code <meta>}/{@code <enc type="msmsg">} stanza. */
    public record MsmsgStanza(String chatJid, String botJid, String stanzaId,
                              EditType editType, String editTargetId,
                              String targetMessageId, String targetSenderJid,
                              long senderTimestampMs,
                              Wa.MessageSecretMessage envelope) {
        /** Message ID the decryption key is bound to. */
        public String keyMessageId() {
            if ((editType == EditType.INNER || editType == EditType.LAST)
                    && editTargetId != null && !editTargetId.isBlank()) {
                return editTargetId;
            }
            return stanzaId;
        }

        public String firstChunkMessageId() {
            return editTargetId != null && !editTargetId.isBlank()
                ? editTargetId : stanzaId;
        }
    }

    /** Returns the parsed msmsg stanza, or null when not a bot reply. */
    public static MsmsgStanza parseMsmsg(BinaryNode stanza) {
        if (stanza == null || !"message".equals(stanza.tag())) return null;
        BinaryNode enc = null;
        BinaryNode bot = null;
        BinaryNode meta = null;
        for (BinaryNode child : stanza.childrenList()) {
            switch (child.tag()) {
                case "enc" -> {
                    if ("msmsg".equals(child.attr("type"))) enc = child;
                }
                case "bot" -> bot = child;
                case "meta" -> meta = child;
                default -> { }
            }
        }
        if (enc == null || enc.bytesContent() == null) return null;
        Wa.MessageSecretMessage envelope;
        try {
            envelope = Wa.MessageSecretMessage.parseFrom(enc.bytesContent());
        } catch (InvalidProtocolBufferException e) {
            return null;
        }
        String from = stanza.attr("from");
        String participant = stanza.attr("participant");
        boolean group = from != null && from.endsWith("@g.us");
        String botJid = participant != null ? participant : from;
        EditType editType = EditType.UNKNOWN;
        String editTargetId = null;
        long senderTimestampMs = 0L;
        if (bot != null) {
            editType = switch (bot.attr("edit", "")) {
                case "first" -> EditType.FIRST;
                case "inner" -> EditType.INNER;
                case "last" -> EditType.LAST;
                case "full" -> EditType.FULL;
                default -> EditType.UNKNOWN;
            };
            editTargetId = bot.attr("edit_target_id");
            senderTimestampMs = parseLong(bot.attr("sender_timestamp_ms"));
        }
        String targetId = meta != null ? meta.attr("target_id") : null;
        String targetSender = meta != null ? meta.attr("target_sender_jid") : null;
        return new MsmsgStanza(group ? from : bare(botJid), bare(botJid),
            stanza.attr("id"), editType, editTargetId, targetId,
            targetSender != null ? bare(targetSender) : null,
            senderTimestampMs, envelope);
    }

    /**
     * Assembles streaming chunks per prompt. Snapshot-style chunks (rich
     * response or protocol edit, or text extending the previous snapshot)
     * replace; plain delta text appends.
     */
    public static final class ChunkAssembler {
        private final Map<String, String> assembled = new java.util.concurrent.ConcurrentHashMap<>();

        public Chunk assemble(MsmsgStanza stanza, Wa.Message decrypted) {
            Wa.Message content = RichMessage.unwrap(decrypted);
            RichMessage.Parsed rich = RichMessage.parse(decrypted);
            String text = rich.text() != null ? rich.text()
                : RichMessage.plainText(decrypted);
            String key = stanza.targetMessageId() != null
                ? stanza.targetMessageId() : stanza.firstChunkMessageId();
            boolean snapshot = rich.isRich()
                || (decrypted != null && decrypted.hasProtocolMessage());
            String previous = assembled.getOrDefault(key, "");
            String next;
            if (text == null) {
                next = previous;
            } else if (snapshot || previous.isEmpty()
                    || text.startsWith(previous)) {
                next = text;
            } else if (previous.endsWith(text)) {
                next = previous;
            } else {
                next = previous + text;
            }
            boolean finalChunk = stanza.editType() == EditType.LAST
                || stanza.editType() == EditType.FULL
                || stanza.editType() == EditType.UNKNOWN;
            if (finalChunk) {
                assembled.remove(key);
            } else {
                assembled.put(key, next);
            }
            return new Chunk(stanza.chatJid(), stanza.botJid(),
                stanza.targetMessageId(), stanza.targetSenderJid(),
                stanza.stanzaId(), stanza.firstChunkMessageId(),
                stanza.editType(), content, text,
                next.isEmpty() ? null : next, rich,
                stanza.senderTimestampMs(), finalChunk);
        }
    }

    private static long parseLong(String value) {
        if (value == null) return 0L;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** Candidate prompt-sender identities for secret lookup/decrypt. */
    public static List<String> senderCandidates(String targetSenderJid,
                                                List<String> ownJids) {
        List<String> out = new ArrayList<>();
        if (targetSenderJid != null) out.add(bare(targetSenderJid));
        if (ownJids != null) {
            for (String own : ownJids) {
                String bareOwn = bare(own);
                if (bareOwn != null && !out.contains(bareOwn)) out.add(bareOwn);
            }
        }
        return out;
    }
}
