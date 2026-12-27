package id.jawa.feature.bot;

import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiBotRichTest {

    private static byte[] secret(int seed) {
        byte[] secret = new byte[32];
        Arrays.fill(secret, (byte) seed);
        return secret;
    }

    @Test
    void richBuilderAndParserRoundTrip() throws Exception {
        Wa.Message message = RichMessage.build(List.of(
            RichMessage.Submessage.text("Halo **dunia**"),
            RichMessage.Submessage.code("java", "System.out.println(1);"),
            RichMessage.Submessage.table("Skor",
                List.of(List.of("Nama", "Nilai"), List.of("Nathan", "100")), true),
            RichMessage.Submessage.inlineImage("https://example.com/a.jpg",
                "kucing", null)));

        assertThat(message.hasRichResponseMessage()).isTrue();
        RichMessage.Parsed parsed = RichMessage.parse(message);
        assertThat(parsed.isRich()).isTrue();
        assertThat(parsed.submessages()).hasSize(4);
        assertThat(parsed.text()).contains("Halo **dunia**")
            .contains("```java").contains("Nathan | 100").contains("kucing");
        assertThat(MessageReceiver.extractText(message)).isEqualTo(parsed.text());

        Wa.Message roundTrip = Wa.Message.parseFrom(
            MessageEncoder.unpad(MessageEncoder.encode(message)));
        assertThat(RichMessage.parse(roundTrip).text()).isEqualTo(parsed.text());
    }

    @Test
    void unifiedJsonRawAndBase64() {
        String json = "{\"response_id\":\"r1\",\"sections\":[{\"text\":\"jawaban\"}]}";
        RichMessage.Parsed raw = RichMessage.parse(
            RichMessage.buildUnified(json, List.of()));
        assertThat(raw.unifiedJson()).isEqualTo(json);
        assertThat(raw.text()).isEqualTo("jawaban");

        String encoded = java.util.Base64.getEncoder()
            .encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Wa.Message base64 = Wa.Message.newBuilder()
            .setRichResponseMessage(Wa.AIRichResponseMessage.newBuilder()
                .setUnifiedResponse(Wa.AIRichResponseUnifiedResponse.newBuilder()
                    .setData(com.google.protobuf.ByteString.copyFromUtf8(encoded))))
            .build();
        assertThat(RichMessage.parse(base64).unifiedJson()).isEqualTo(json);
    }

    @Test
    void directPromptCarriesSecretAndPersona() {
        Wa.Message prompt = BotMessages.directPrompt("halo",
            BotMessages.META_AI_PERSONA, secret(7));
        assertThat(prompt.getExtendedTextMessage().getText()).isEqualTo("halo");
        assertThat(prompt.getMessageContextInfo().getMessageSecret().size())
            .isEqualTo(32);
        assertThat(prompt.getMessageContextInfo().getBotMetadata().getPersonaId())
            .isEqualTo(BotMessages.META_AI_PERSONA);
        assertThat(prompt.getMessageContextInfo().getBotMetadata()
            .getCapabilityMetadata().getCapabilitiesList()).isNotEmpty();
    }

    @Test
    void legacyBotJidResolvesToFbidAndThreadAttaches() {
        assertThat(BotMessages.resolveBotJid(
            BotMessages.LEGACY_META_AI_JID, "867051314767696$1516093456810924"))
            .isEqualTo(BotMessages.META_AI_JID);
        assertThat(BotMessages.resolveBotJid(
            "13135550002@s.whatsapp.net", null))
            .isEqualTo(BotMessages.META_AI_JID);
        assertThat(BotMessages.resolveBotJid(
            "999@s.whatsapp.net", "123456789$42"))
            .isEqualTo("123456789@bot");
        Wa.Message prompt = BotMessages.withBotThread(
            BotMessages.directPrompt("halo", BotMessages.META_AI_PERSONA, secret(7)),
            BotMessages.META_AI_JID, "thread-1");
        assertThat(prompt.getMessageContextInfo().getThreadIdList()).hasSize(1);
        assertThat(prompt.getMessageContextInfo().getThreadId(0).getThreadType())
            .isEqualTo(Wa.ThreadID.ThreadType.AI_THREAD);
        assertThat(prompt.getMessageContextInfo().getThreadId(0).getThreadKey().getId())
            .isEqualTo("thread-1");
        assertThat(prompt.getMessageContextInfo().getBotMetadata()
            .getBotThreadInfo().getClientInfo().getType())
            .isEqualTo(Wa.AIThreadInfo.AIThreadClientInfo.AIThreadType.DEFAULT);
        assertThat(prompt.getMessageContextInfo().getBotMetadata()
            .getCapabilityMetadata().getCapabilitiesList()).hasSizeGreaterThan(10);
    }

    @Test
    void inlinePromptSidecarHidesRawSecret() {
        byte[] secret = secret(9);
        BotMessages.InlinePrompt prompt = BotMessages.inlinePrompt(
            "@867051314767696 halo", BotMessages.META_AI_JID,
            BotMessages.META_AI_PERSONA, secret);
        assertThat(prompt.groupMessage().hasBotInvokeMessage()).isTrue();
        assertThat(prompt.groupMessage().getMessageContextInfo()
            .getMessageSecret().toByteArray()).isEqualTo(secret);
        assertThat(prompt.sidecarMessage().getMessageContextInfo()
            .hasMessageSecret()).isFalse();
        assertThat(prompt.sidecarMessage().getMessageContextInfo()
            .getBotMessageSecret().toByteArray())
            .isEqualTo(BotMessages.botMessageSecret(secret));
        Wa.Message inner = prompt.groupMessage().getBotInvokeMessage().getMessage();
        assertThat(inner.getExtendedTextMessage().getContextInfo()
            .getMentionedJidList()).containsExactly(BotMessages.META_AI_JID);
    }

    @Test
    void msmsgRoundTripAndWrongSecretFails() {
        Wa.Message reply = RichMessage.build(List.of(
            RichMessage.Submessage.text("jawaban AI")));
        Wa.MessageSecretMessage envelope = BotMessages.encryptMsmsg(secret(3),
            "CHUNK1", "123@lid", BotMessages.META_AI_JID, reply);
        Wa.Message decrypted = BotMessages.decryptMsmsg(secret(3),
            "CHUNK1", "123@lid", BotMessages.META_AI_JID, envelope);
        assertThat(RichMessage.parse(decrypted).text()).isEqualTo("jawaban AI");
        assertThatThrownBy(() -> BotMessages.decryptMsmsg(secret(4),
            "CHUNK1", "123@lid", BotMessages.META_AI_JID, envelope))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    void chunkStanzaParseAndAssembly() {
        byte[] secret = secret(5);
        BotMessages.ChunkAssembler assembler = new BotMessages.ChunkAssembler();

        Wa.Message first = MessageEncoder.text("Halo ");
        BinaryNode firstStanza = chunkStanza("C1", "first", null, "P1",
            BotMessages.encryptMsmsg(secret, "C1", "123@lid",
                BotMessages.META_AI_JID, first));
        BotMessages.MsmsgStanza parsedFirst = BotMessages.parseMsmsg(firstStanza);
        assertThat(parsedFirst).isNotNull();
        assertThat(parsedFirst.editType()).isEqualTo(BotMessages.EditType.FIRST);
        assertThat(parsedFirst.targetMessageId()).isEqualTo("P1");
        BotMessages.Chunk chunk1 = assembler.assemble(parsedFirst,
            BotMessages.decryptMsmsg(secret, parsedFirst.keyMessageId(),
                "123@lid", BotMessages.META_AI_JID, parsedFirst.envelope()));
        assertThat(chunk1.assembledText()).isEqualTo("Halo ");
        assertThat(chunk1.finalChunk()).isFalse();

        Wa.Message last = RichMessage.build(List.of(
            RichMessage.Submessage.text("Halo dunia")));
        BinaryNode lastStanza = chunkStanza("C2", "last", "C1", "P1",
            BotMessages.encryptMsmsg(secret, "C1", "123@lid",
                BotMessages.META_AI_JID, last));
        BotMessages.MsmsgStanza parsedLast = BotMessages.parseMsmsg(lastStanza);
        assertThat(parsedLast.keyMessageId()).isEqualTo("C1");
        BotMessages.Chunk chunk2 = assembler.assemble(parsedLast,
            BotMessages.decryptMsmsg(secret, parsedLast.keyMessageId(),
                "123@lid", BotMessages.META_AI_JID, parsedLast.envelope()));
        assertThat(chunk2.assembledText()).isEqualTo("Halo dunia");
        assertThat(chunk2.finalChunk()).isTrue();
        assertThat(chunk2.rich().isRich()).isTrue();
    }

    private static BinaryNode chunkStanza(String id, String edit,
                                          String editTarget, String promptId,
                                          Wa.MessageSecretMessage envelope) {
        Map<String, String> botAttrs = editTarget == null
            ? Map.of("edit", edit, "sender_timestamp_ms", "1700000000000")
            : Map.of("edit", edit, "edit_target_id", editTarget,
                "sender_timestamp_ms", "1700000001000");
        return new BinaryNode("message",
            Map.of("id", id, "from", BotMessages.META_AI_JID, "type", "text"),
            List.of(
                new BinaryNode("bot", botAttrs, null),
                new BinaryNode("meta", Map.of(
                    "target_id", promptId,
                    "target_sender_jid", "123@lid"), null),
                new BinaryNode("enc", Map.of("v", "2", "type", "msmsg"),
                    envelope.toByteArray())));
    }

    @Test
    void reportingTokenDeterministicAndCanonical() {
        Wa.Message message = BotMessages.withBotContext(
            MessageEncoder.text("halo grup"), null, secret(11), null);
        byte[] token = ReportingToken.token(message, "MSG1",
            "62812@s.whatsapp.net", "120@g.us");
        assertThat(token).hasSize(16);
        assertThat(ReportingToken.token(message, "MSG1",
            "62812@s.whatsapp.net", "120@g.us")).isEqualTo(token);
        assertThat(ReportingToken.token(message, "MSG2",
            "62812@s.whatsapp.net", "120@g.us")).isNotEqualTo(token);

        BinaryNode node = ReportingToken.node(message, "MSG1",
            "62812@s.whatsapp.net", "120@g.us");
        assertThat(node.tag()).isEqualTo("reporting");
        assertThat(node.childrenList().get(0).attr("v")).isEqualTo("2");
        assertThat(node.childrenList().get(0).bytesContent()).isEqualTo(token);

        // Context info (secret) must not change canonical content.
        Wa.Message otherSecret = BotMessages.withBotContext(
            MessageEncoder.text("halo grup"), null, secret(12), null);
        byte[] canonicalA = ReportingToken.extractContent(
            message.toByteArray(), ReportingToken.FIELDS);
        byte[] canonicalB = ReportingToken.extractContent(
            otherSecret.toByteArray(), ReportingToken.FIELDS);
        assertThat(canonicalA).isEqualTo(canonicalB);
        assertThat(new String(canonicalA, java.nio.charset.StandardCharsets.UTF_8))
            .contains("halo grup");

        assertThat(ReportingToken.eligible(message)).isTrue();
        assertThat(ReportingToken.eligible(MessageEncoder.reaction(
            "120@g.us", "M1", "62812@s.whatsapp.net", false, "x", 1L))).isFalse();
    }

    @Test
    void richEditWrapperParses() {
        Wa.Message rich = RichMessage.build(List.of(
            RichMessage.Submessage.text("versi baru")));
        Wa.Message edit = MessageEncoder.edit("867051314767696@bot", "C1",
            rich, 1700000000000L);
        assertThat(RichMessage.parse(edit).text()).isEqualTo("versi baru");
        assertThat(MessageReceiver.extractText(edit)).isEqualTo("versi baru");
    }

    @Test
    void deviceSentWrapperKeepsDestinationThreadAndSecret() {
        Wa.Message prompt = BotMessages.withBotThread(
            BotMessages.directPrompt("halo", BotMessages.META_AI_PERSONA,
                secret(21)),
            BotMessages.META_AI_JID, "hp-thread-1");
        Wa.Message plainInner = Wa.Message.newBuilder()
            .setExtendedTextMessage(Wa.Message.ExtendedTextMessage.newBuilder()
                .setText("halo"))
            .build();
        Wa.Message dsm = Wa.Message.newBuilder()
            .setDeviceSentMessage(Wa.Message.DeviceSentMessage.newBuilder()
                .setDestinationJid(BotMessages.META_AI_JID)
                .setMessage(plainInner))
            .setMessageContextInfo(prompt.getMessageContextInfo())
            .build();
        MessageReceiver.Unwrapped unwrapped =
            MessageReceiver.unwrapWithContext(dsm);
        assertThat(unwrapped.destinationJid())
            .isEqualTo(BotMessages.META_AI_JID);
        assertThat(unwrapped.message().getExtendedTextMessage().getText())
            .isEqualTo("halo");
        assertThat(unwrapped.message().getMessageContextInfo()
            .getMessageSecret().toByteArray()).isEqualTo(secret(21));
        assertThat(unwrapped.message().getMessageContextInfo()
            .getThreadId(0).getThreadKey().getId()).isEqualTo("hp-thread-1");
        MessageReceiver.Decoded decoded = new MessageReceiver.Decoded(
            "123@lid", null, "M1", "msg", unwrapped.message(), "halo", null,
            1700000000L, null, null, 0,
            id.jawa.feature.status.StatusMessages.StatusKind.NONE,
            false, false, false, unwrapped.destinationJid(), null);
        assertThat(decoded.chatJid()).isEqualTo(BotMessages.META_AI_JID);
        assertThat(id.jawa.feature.messaging.MessageSecretManager
            .secretOfLayers(dsm)).isEqualTo(secret(21));
    }
}
