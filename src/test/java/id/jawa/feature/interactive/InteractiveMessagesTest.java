package id.jawa.feature.interactive;

import id.jawa.feature.messaging.BizNode;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.MessageSecretCrypto;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InteractiveMessagesTest {

    @Test
    void bizNodeMatchesCurrentWhatsAppWeb() {
        Wa.Message cta = MessageEncoder.interactiveCtaButtons("hi", null,
            List.of(MessageEncoder.CtaButton.quickReply("Yes", "y"),
                InteractiveMessages.catalogButton("Catalog", "62812@s.whatsapp.net")));
        BinaryNode biz = BizNode.buildIfNeeded(cta);
        assertThat(biz.attrs()).isEmpty();
        BinaryNode interactive = biz.childrenList().get(0);
        assertThat(interactive.attr("type")).isEqualTo("native_flow");
        BinaryNode flow = interactive.childrenList().get(0);
        assertThat(flow.attr("name")).isEqualTo("mixed");
        assertThat(flow.attr("v")).isEqualTo("9");

        Wa.Message list = MessageEncoder.listMessage("t", "b", null, "open",
            List.of(new MessageEncoder.ListSection("s",
                List.of(new MessageEncoder.ListRow("1", "One", null)))));
        BinaryNode listBiz = BizNode.buildIfNeeded(list);
        assertThat(listBiz.childrenList().get(0).attr("type"))
            .isEqualTo("single_select");

        Wa.Message pay = MessageEncoder.interactiveCtaButtons("pay", null,
            List.of(new MessageEncoder.CtaButton("review_and_pay", "{}")));
        BinaryNode payBiz = BizNode.buildIfNeeded(pay);
        assertThat(payBiz.attr("native_flow_name")).isEqualTo("order_details");
        assertThat(payBiz.childrenList()).isEmpty();
    }

    @Test
    void buttonListAndReplyButtonsUseNativeFlow() {
        Wa.Message list = MessageEncoder.buttonListMessage(
            "Menu", "Pilih menu", "JaWa", "Buka menu",
            List.of(new MessageEncoder.ListSection("Menu", List.of(
                new MessageEncoder.ListRow("ping", "Ping", "Cek bot")))));
        assertThat(list.hasListMessage()).isFalse();
        var listButtons = list.getInteractiveMessage()
            .getNativeFlowMessage().getButtonsList();
        assertThat(listButtons).hasSize(1);
        assertThat(listButtons.get(0).getName()).isEqualTo("single_select");
        assertThat(listButtons.get(0).getButtonParamsJson())
            .contains("\"title\":\"Buka menu\"")
            .contains("\"id\":\"ping\"");
        assertThat(list.getInteractiveMessage().getBody().getText())
            .isEqualTo("*Menu*\nPilih menu");
        assertThat(BizNode.buildIfNeeded(
            MessageEncoder.viewOnce(list))).isNotNull();

        Wa.Message buttons = MessageEncoder.replyButtonsMessage(
            "Pilih", "JaWa", List.of(
                new MessageEncoder.QuickReplyButton("ping", "Ping"),
                new MessageEncoder.QuickReplyButton("info", "Info")));
        assertThat(buttons.hasButtonsMessage()).isFalse();
        var flows = buttons.getInteractiveMessage()
            .getNativeFlowMessage().getButtonsList();
        assertThat(flows).hasSize(2);
        assertThat(flows.get(0).getName()).isEqualTo("quick_reply");
        assertThat(flows.get(0).getButtonParamsJson())
            .contains("\"display_text\":\"Ping\"")
            .contains("\"id\":\"ping\"");
        assertThatThrownBy(() -> MessageEncoder.replyButtonsMessage(
            "x", null, List.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void catalogButtonsCarryBusinessNumber() {
        var cta = InteractiveMessages.catalogButton("Lihat", "62812:3@s.whatsapp.net");
        assertThat(cta.name()).isEqualTo("cta_catalog");
        assertThat(cta.paramsJson()).contains("\"business_phone_number\":\"62812\"");
        var msg = InteractiveMessages.catalogMessageButton("Lihat", "62812@s.whatsapp.net");
        assertThat(msg.name()).isEqualTo("catalog_message");
    }

    @Test
    void galaxyMessageCarriesFlowButton() {
        var flow = InteractiveMessages.GalaxyFlow.navigate(
            "1307913409923914", "1:1307913409923914:abc",
            "Rate experience", "QUESTION_ONE", Map.of("user_id", "123"));
        Wa.Message msg = InteractiveMessages.galaxyMessage(
            "bot ini menggunakan original base polosan dari github",
            "vandebry10-star/wesker-bot", flow);
        var interactive = msg.getInteractiveMessage();
        assertThat(interactive.getBody().getText()).contains("original base");
        assertThat(interactive.getFooter().getText())
            .isEqualTo("vandebry10-star/wesker-bot");
        var buttons = interactive.getNativeFlowMessage().getButtonsList();
        assertThat(buttons).hasSize(1);
        assertThat(buttons.get(0).getName()).isEqualTo("galaxy_message");
        assertThat(buttons.get(0).getButtonParamsJson())
            .contains("\"mode\":\"published\"")
            .contains("\"flow_message_version\":\"3\"")
            .contains("\"flow_id\":\"1307913409923914\"")
            .contains("\"flow_cta\":\"Rate experience\"")
            .contains("\"flow_action\":\"navigate\"")
            .contains("\"screen\":\"QUESTION_ONE\"")
            .contains("\"user_id\":\"123\"")
            .contains("\"flow_name\":\"Rate experience\"");
        assertThat(BizNode.buildIfNeeded(MessageEncoder.viewOnce(msg)))
            .isNotNull();

        var header = Wa.Message.ImageMessage.newBuilder()
            .setMimetype("image/jpeg").build();
        Wa.Message withHeader = InteractiveMessages.galaxyMessage(
            "body", null,
            InteractiveMessages.GalaxyFlow.dataExchange("1", "tok", "Open"),
            header);
        assertThat(withHeader.getInteractiveMessage().getHeader()
            .getHasMediaAttachment()).isTrue();
        assertThat(withHeader.getInteractiveMessage().getHeader()
            .hasImageMessage()).isTrue();
        assertThat(withHeader.getInteractiveMessage()
            .getNativeFlowMessage().getButtons(0).getButtonParamsJson())
            .contains("\"flow_action\":\"data_exchange\"")
            .doesNotContain("flow_action_payload");

        assertThatThrownBy(() -> new InteractiveMessages.GalaxyFlow(
            "", "tok", "Open"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InteractiveMessages.GalaxyFlow.navigate(
            "1", "tok", "Open", ""))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InteractiveMessages.galaxyMessage(
            "", null, flow))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void templateBuilder() {
        Wa.Message msg = InteractiveMessages.templateMessage("Title", "Body",
            "Footer", "tpl-1", List.of(
                InteractiveMessages.TemplateButton.quickReply("Yes", "yes"),
                InteractiveMessages.TemplateButton.url("Site", "https://x.test"),
                InteractiveMessages.TemplateButton.call("Call", "62812")));
        var template = msg.getTemplateMessage();
        assertThat(template.getTemplateId()).isEqualTo("tpl-1");
        var hydrated = template.getHydratedFourRowTemplate();
        assertThat(hydrated.getHydratedTitleText()).isEqualTo("Title");
        assertThat(hydrated.getHydratedButtonsCount()).isEqualTo(3);
        assertThat(hydrated.getHydratedButtons(0).getQuickReplyButton().getId())
            .isEqualTo("yes");
        assertThat(hydrated.getHydratedButtons(1).getUrlButton().getUrl())
            .isEqualTo("https://x.test");
        assertThat(MessageReceiver.extractText(msg)).isEqualTo("Body");
        assertThat(BizNode.buildIfNeeded(msg)).isNotNull();
    }

    @Test
    void pollV6AndQuizSlots() {
        Wa.Message v6 = InteractiveMessages.pollMessage("Dinner?",
            List.of("Pizza", "Sushi"), 1,
            new InteractiveMessages.PollOptions(1_800_000_000_000L, true, true));
        assertThat(v6.hasPollCreationMessageV6()).isTrue();
        var poll = v6.getPollCreationMessageV6();
        assertThat(poll.getEndTime()).isEqualTo(1_800_000_000_000L);
        assertThat(poll.getHideParticipantName()).isTrue();
        assertThat(poll.getAllowAddOption()).isTrue();
        assertThat(MessageSecretManager.pollOf(v6).getName()).isEqualTo("Dinner?");
        assertThat(MessageReceiver.extractText(v6)).isEqualTo("[Poll] Dinner?");

        Wa.Message plain = InteractiveMessages.pollMessage("Dinner?",
            List.of("Pizza", "Sushi"), 1, InteractiveMessages.PollOptions.NONE);
        assertThat(plain.hasPollCreationMessageV3()).isTrue();

        Wa.Message quiz = InteractiveMessages.quizMessage("2+2?",
            List.of("3", "4"), "4");
        assertThat(quiz.hasPollCreationMessageV5()).isTrue();
        assertThat(quiz.getPollCreationMessageV5().getPollType())
            .isEqualTo(Wa.Message.PollType.QUIZ);
        assertThat(quiz.getPollCreationMessageV5().getCorrectAnswer()
            .getOptionName()).isEqualTo("4");
        assertThat(MessageReceiver.extractText(quiz)).isEqualTo("[Quiz] 2+2?");
        assertThatThrownBy(() -> InteractiveMessages.quizMessage("q",
            List.of("a", "b"), "c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InteractiveMessages.pollMessage("q",
            List.of("a", "a"), 1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void imagePollAndAddOption() {
        Wa.Message.ImageMessage image = Wa.Message.ImageMessage.newBuilder()
            .setFileSha256(com.google.protobuf.ByteString.copyFrom(new byte[32]))
            .build();
        Wa.Message poll = InteractiveMessages.imagePollMessage("Cover?",
            List.of(new InteractiveMessages.ImagePollOption("A", image),
                new InteractiveMessages.ImagePollOption("B", image)), 1);
        var creation = poll.getPollCreationMessageV3();
        assertThat(creation.getPollContentType())
            .isEqualTo(Wa.Message.PollContentType.IMAGE);
        assertThat(creation.getOptions(0).getOptionHash())
            .isEqualTo(InteractiveMessages.imageOptionHash("A", new byte[32]));
        assertThat(creation.getOptions(0).getOptionHash())
            .isNotEqualTo(creation.getOptions(1).getOptionHash());

        Wa.Message child = InteractiveMessages.imagePollOptionMessage(
            "123@g.us", "62812@s.whatsapp.net", "POLL1", true, 1, image);
        var inner = child.getPollCreationOptionImageMessage().getMessage();
        var assoc = inner.getMessageContextInfo().getMessageAssociation();
        assertThat(assoc.getAssociationType())
            .isEqualTo(Wa.MessageAssociation.AssociationType.MEDIA_POLL);
        assertThat(assoc.getParentMessageKey().getId()).isEqualTo("POLL1");
        assertThat(assoc.getMessageIndex()).isEqualTo(1);

        Wa.Message add = InteractiveMessages.pollAddOptionMessage(
            "123@g.us", "62812@s.whatsapp.net", "POLL1", false, "Coffee");
        assertThat(add.getPollAddOptionMessage().getAddOption().getOptionName())
            .isEqualTo("Coffee");
        assertThat(MessageReceiver.extractText(add)).isEqualTo("[Poll option] Coffee");
    }


    @Test
    void imagePollOrderingKeepsNamesHashesAndChildIndexesAligned() {
        List<String> names = List.of("Merah", "Hijau", "Biru", "Kuning");
        List<InteractiveMessages.ImagePollOption> options = new java.util.ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            byte[] hash = new byte[32];
            java.util.Arrays.fill(hash, (byte) (i + 1));
            options.add(new InteractiveMessages.ImagePollOption(names.get(i),
                Wa.Message.ImageMessage.newBuilder()
                    .setFileSha256(com.google.protobuf.ByteString.copyFrom(hash))
                    .setCaption(names.get(i))
                    .build()));
        }
        Wa.Message poll = InteractiveMessages.imagePollMessage(
            "Warna apa?", options, 1);
        var creation = poll.getPollCreationMessageV3();
        assertThat(creation.getOptionsList())
            .extracting(Wa.Message.PollCreationMessage.Option::getOptionName)
            .containsExactlyElementsOf(names);
        for (int i = 0; i < names.size(); i++) {
            byte[] hash = new byte[32];
            java.util.Arrays.fill(hash, (byte) (i + 1));
            assertThat(creation.getOptions(i).getOptionHash()).isEqualTo(
                InteractiveMessages.imageOptionHash(names.get(i), hash));
            Wa.Message child = InteractiveMessages.imagePollOptionMessage(
                "6281@s.whatsapp.net", "6281@s.whatsapp.net", "POLL-ORDER",
                true, i, options.get(i).image());
            var inner = child.getPollCreationOptionImageMessage().getMessage();
            assertThat(inner.getMessageContextInfo().getMessageAssociation()
                .getMessageIndex()).isEqualTo(i);
            assertThat(inner.getImageMessage().getCaption()).isEqualTo(names.get(i));
            assertThat(inner.getImageMessage().getFileSha256().toByteArray())
                .isEqualTo(hash);
        }
    }

    @Test
    void eventAndRsvpRoundTrip() {
        byte[] secret = new byte[32];
        java.util.Arrays.fill(secret, (byte) 7);
        Wa.Message event = InteractiveMessages.eventMessage(
            new InteractiveMessages.EventDetails("Meetup", "Bring snacks",
                1_800_000_000L, 1_800_003_600L, "https://x.test/join",
                true, true, 900), secret);
        assertThat(event.getEventMessage().getName()).isEqualTo("Meetup");
        assertThat(MessageReceiver.extractText(event))
            .isEqualTo("[Event] Meetup - Bring snacks");

        var enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.EVENT_RESPONSE, secret, "EV1",
            "62812@s.whatsapp.net", "62813@s.whatsapp.net",
            InteractiveMessages.eventResponse(InteractiveMessages.Rsvp.GOING, 2)
                .toByteArray());
        Wa.Message.EncEventResponseMessage wire =
            Wa.Message.EncEventResponseMessage.newBuilder()
                .setEncPayload(com.google.protobuf.ByteString.copyFrom(enc.encPayload()))
                .setEncIv(com.google.protobuf.ByteString.copyFrom(enc.encIv()))
                .build();
        var decoded = MessageSecretCrypto.decryptEventResponse(secret, "EV1",
            "62812@s.whatsapp.net", "62813@s.whatsapp.net", wire);
        assertThat(decoded.getResponse()).isEqualTo(
            Wa.Message.EventResponseMessage.EventResponseType.GOING);
        assertThat(decoded.getExtraGuestCount()).isEqualTo(2);
    }

    @Test
    void groupReactionKeyOmitsParticipantForOwnMessage() {
        Wa.Message own = MessageEncoder.reaction(
            "120363@g.us", "MSG1", "62812@s.whatsapp.net", true, "🔥", 1L);
        var ownKey = own.getReactionMessage().getKey();
        assertThat(ownKey.getFromMe()).isTrue();
        assertThat(ownKey.hasParticipant()).isFalse();

        Wa.Message other = MessageEncoder.reaction(
            "120363@g.us", "MSG2", "12345@lid", false, "🔥", 1L);
        var otherKey = other.getReactionMessage().getKey();
        assertThat(otherKey.getFromMe()).isFalse();
        assertThat(otherKey.getParticipant()).isEqualTo("12345@lid");
    }
}
