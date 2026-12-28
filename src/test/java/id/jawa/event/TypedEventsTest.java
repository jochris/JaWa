package id.jawa.event;

import com.google.protobuf.ByteString;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TypedEventsTest {

    @Test
    void parsesGroupParticipantNotification() {
        BinaryNode node = BinaryNode.children("notification",
            Map.of("from", "123@g.us", "participant", "6281@s.whatsapp.net", "t", "99"),
            List.of(BinaryNode.children("add", Map.of(), List.of(
                BinaryNode.of("participant", Map.of("jid", "6282@s.whatsapp.net")),
                BinaryNode.of("participant", Map.of("jid", "6283@lid"))))));
        TypedEvents.GroupParticipantEvent event = TypedEvents.groupEvent(node);
        assertThat(event.action()).isEqualTo(TypedEvents.GroupAction.ADD);
        assertThat(event.participants()).containsExactly(
            "6282@s.whatsapp.net", "6283@lid");
        assertThat(event.actorJid()).isEqualTo("6281@s.whatsapp.net");
        assertThat(event.timestamp()).isEqualTo(99L);
    }

    @Test
    void parsesPresenceAndChatstate() {
        TypedEvents.PresenceEvent presence = TypedEvents.presenceEvent(
            BinaryNode.of("presence", Map.of("from", "6281@s.whatsapp.net",
                "type", "unavailable", "last", "1234")));
        assertThat(presence.state()).isEqualTo(TypedEvents.PresenceState.UNAVAILABLE);
        assertThat(presence.lastSeen()).isEqualTo(1234L);
        TypedEvents.PresenceEvent typing = TypedEvents.presenceEvent(
            BinaryNode.children("chatstate",
                Map.of("from", "123@g.us", "participant", "6281@s.whatsapp.net"),
                List.of(BinaryNode.of("composing", Map.of("media", "audio")))));
        assertThat(typing.state()).isEqualTo(TypedEvents.PresenceState.RECORDING);
        assertThat(typing.chatJid()).isEqualTo("123@g.us");
    }

    @Test
    void parsesEditAndPinUpdates() {
        Wa.Message edited = Wa.Message.newBuilder().setProtocolMessage(
            Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_EDIT)
                .setKey(Wa.MessageKey.newBuilder().setId("OLD"))
                .setEditedMessage(Wa.Message.newBuilder()
                    .setConversation("baru"))).build();
        MessageReceiver.Decoded decoded = new MessageReceiver.Decoded(
            "6281@s.whatsapp.net", null, "NEW", "msg", edited, null, null, 7L);
        TypedEvents.MessageUpdateEvent event = TypedEvents.messageUpdate(decoded);
        assertThat(event.kind()).isEqualTo(TypedEvents.MessageUpdateKind.EDIT);
        assertThat(event.targetMsgId()).isEqualTo("OLD");
        assertThat(event.text()).isEqualTo("baru");

        Wa.Message pin = Wa.Message.newBuilder().setPinInChatMessage(
            Wa.Message.PinInChatMessage.newBuilder()
                .setType(Wa.Message.PinInChatMessage.Type.PIN_FOR_ALL)
                .setKey(Wa.MessageKey.newBuilder().setId("TARGET"))).build();
        MessageReceiver.Decoded pinDecoded = new MessageReceiver.Decoded(
            "6281@s.whatsapp.net", null, "PIN", "msg", pin, null, null, 8L);
        assertThat(TypedEvents.messageUpdate(pinDecoded).kind())
            .isEqualTo(TypedEvents.MessageUpdateKind.PIN);
    }

    @Test
    void parsesAppStateChatAndContactUpserts() {
        Wa.SyncActionData chat = Wa.SyncActionData.newBuilder()
            .setIndex(ByteString.copyFrom(
                "[\"archive\",\"6281@s.whatsapp.net\"]", StandardCharsets.UTF_8))
            .setValue(Wa.SyncActionValue.newBuilder().setTimestamp(5L)
                .setArchiveChatAction(Wa.SyncActionValue.ArchiveChatAction
                    .newBuilder().setArchived(true))).build();
        List<Object> chatEvents = TypedEvents.appStateEvents(
            new AppStateProcessor.Mutation(
                Wa.SyncdMutation.SyncdOperation.SET, chat, null, null));
        assertThat(chatEvents).hasSize(1);
        assertThat(((TypedEvents.ChatUpsertEvent) chatEvents.get(0)).archived())
            .isTrue();

        Wa.SyncActionData contact = Wa.SyncActionData.newBuilder()
            .setIndex(ByteString.copyFrom(
                "[\"contact\",\"6281@s.whatsapp.net\"]", StandardCharsets.UTF_8))
            .setValue(Wa.SyncActionValue.newBuilder()
                .setContactAction(Wa.SyncActionValue.ContactAction.newBuilder()
                    .setFullName("Nathan").setPnJid("6281@s.whatsapp.net")))
            .build();
        List<Object> contactEvents = TypedEvents.appStateEvents(
            new AppStateProcessor.Mutation(
                Wa.SyncdMutation.SyncdOperation.SET, contact, null, null));
        assertThat(((TypedEvents.ContactUpsertEvent) contactEvents.get(0)).fullName())
            .isEqualTo("Nathan");
    }
}
