package id.jawa.feature.status;

import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatusMessagesTest {

    @Test
    void audienceNormalizationRejectsMixedDomains() {
        assertThat(StatusMessages.normalizeAudience(List.of(
            "62812:4@s.whatsapp.net", "62812@s.whatsapp.net",
            "62813@s.whatsapp.net")))
            .containsExactly("62812@s.whatsapp.net", "62813@s.whatsapp.net");
        assertThatThrownBy(() -> StatusMessages.normalizeAudience(List.of(
            "62812@s.whatsapp.net", "12345@lid")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("mixes LID and PN");
        assertThatThrownBy(() -> StatusMessages.StatusSendOptions.audience(List.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mentionsLimitedToFiveAndMetaShape() {
        List<String> six = List.of(
            "1@s.whatsapp.net", "2@s.whatsapp.net", "3@s.whatsapp.net",
            "4@s.whatsapp.net", "5@s.whatsapp.net", "6@s.whatsapp.net");
        assertThatThrownBy(() -> StatusMessages.normalizeMentions(six))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("limited to 5");

        BinaryNode meta = StatusMessages.mentionedUsersMetaNode(List.of(
            "62812@s.whatsapp.net", "120363@g.us"));
        assertThat(meta.tag()).isEqualTo("meta");
        assertThat(meta.child("mentioned_users").children("to"))
            .extracting(node -> node.attr("jid"))
            .containsExactly("62812@s.whatsapp.net", "120363@g.us");
    }

    @Test
    void groupStatusWrapperAndMeta() {
        Wa.Message wrapped = StatusMessages.groupStatusMessage(
            MessageEncoder.statusTextMessage("Halo grup", 0xFF007ACC, 1));
        assertThat(wrapped.hasGroupStatusMessageV2()).isTrue();
        Wa.Message inner = wrapped.getGroupStatusMessageV2().getMessage();
        assertThat(inner.getExtendedTextMessage().getText()).isEqualTo("Halo grup");
        assertThat(inner.getExtendedTextMessage().getContextInfo().getIsGroupStatus())
            .isTrue();
        assertThat(StatusMessages.isGroupStatusPayload(wrapped)).isTrue();
        assertThat(StatusMessages.unwrapStatusWrapper(wrapped)).isEqualTo(inner);

        BinaryNode meta = StatusMessages.groupStatusMetaNode();
        assertThat(meta.attr("is_group_status")).isEqualTo("true");
        assertThat(meta.attr("origin")).isEqualTo("group_status");
        assertThat(GroupSender.stanzaType(wrapped)).isEqualTo("text");
    }

    @Test
    void mentionNoticeContactAndGroup() {
        Wa.Message contact = StatusMessages.statusMentionMessage(
            "62812@s.whatsapp.net", "STATUS1", "62899@s.whatsapp.net");
        assertThat(contact.hasStatusMentionMessage()).isTrue();
        Wa.Message protocol = contact.getStatusMentionMessage().getMessage();
        assertThat(protocol.getProtocolMessage().getType())
            .isEqualTo(Wa.Message.ProtocolMessage.Type.STATUS_MENTION_MESSAGE);
        assertThat(protocol.getProtocolMessage().getKey().getRemoteJid())
            .isEqualTo("status@broadcast");
        assertThat(protocol.getProtocolMessage().getKey().getId()).isEqualTo("STATUS1");
        assertThat(protocol.getProtocolMessage().getKey().getParticipant())
            .isEqualTo("62899@s.whatsapp.net");
        assertThat(contact.getMessageContextInfo().getMessageSecret().size())
            .isEqualTo(32);
        assertThat(StatusMessages.isStatusMention(contact)).isTrue();

        Wa.Message group = StatusMessages.statusMentionMessage(
            "120363@g.us", "STATUS1", "12345@lid");
        assertThat(group.hasGroupStatusMentionMessage()).isTrue();
        assertThat(group.hasStatusMentionMessage()).isFalse();
    }

    @Test
    void revokeBuildersPersonalAndGroupAdmin() {
        Wa.Message personal = StatusMessages.revokeMessage(
            "status@broadcast", "STATUS1", null, true);
        assertThat(personal.getProtocolMessage().getType())
            .isEqualTo(Wa.Message.ProtocolMessage.Type.REVOKE);
        assertThat(personal.getProtocolMessage().getKey().getRemoteJid())
            .isEqualTo("status@broadcast");
        assertThat(personal.getProtocolMessage().getKey().getFromMe()).isTrue();

        Wa.Message admin = StatusMessages.revokeMessage(
            "120363@g.us", "STATUS2", "12345:2@lid", false);
        assertThat(admin.getProtocolMessage().getKey().getFromMe()).isFalse();
        assertThat(admin.getProtocolMessage().getKey().getParticipant())
            .isEqualTo("12345@lid");
    }

    @Test
    void privacySetterIqAndAppState() {
        BinaryNode iq = StatusMessages.statusPrivacySetterIq(
            "IQ1", "allowlist", List.of("62812:3@s.whatsapp.net"));
        assertThat(iq.attr("xmlns")).isEqualTo("status");
        assertThat(iq.attr("type")).isEqualTo("set");
        BinaryNode list = iq.child("privacy").child("list");
        assertThat(list.attr("type")).isEqualTo("whitelist");
        assertThat(list.child("user").attr("jid"))
            .isEqualTo("62812@s.whatsapp.net");

        BinaryNode contacts = StatusMessages.statusPrivacySetterIq(
            "IQ2", "contacts", List.of("62812@s.whatsapp.net"));
        assertThat(contacts.child("privacy").child("list").childrenList()).isEmpty();

        AppStateActions.Pending pending = AppStateActions.statusPrivacy(
            "blacklist", List.of("62813@s.whatsapp.net"));
        assertThat(pending.collection().wire).isEqualTo("regular_high");
        assertThat(pending.index()).containsExactly("status_privacy");
        assertThat(pending.value().getStatusPrivacy().getMode())
            .isEqualTo(Wa.SyncActionValue.StatusPrivacyAction
                .StatusDistributionMode.DENY_LIST);
        assertThat(pending.value().getStatusPrivacy().getUserJidList())
            .containsExactly("62813@s.whatsapp.net");
    }

    @Test
    void classifyTopLevelStatusStanzas() {
        BinaryNode personal = new BinaryNode("status", Map.of(
            "from", "status@broadcast",
            "participant", "12345@lid",
            "id", "S1"), List.of(new BinaryNode("meta",
                Map.of("session_scope", "status"), null)));
        assertThat(StatusMessages.classify(personal))
            .isEqualTo(StatusMessages.StatusKind.PERSONAL);
        assertThat(StatusMessages.hasStatusSessionScope(personal)).isTrue();

        BinaryNode group = new BinaryNode("status", Map.of(
            "from", "120363@g.us",
            "participant", "12345@lid",
            "id", "S2"), null);
        assertThat(StatusMessages.classify(group))
            .isEqualTo(StatusMessages.StatusKind.GROUP);

        BinaryNode groupMessage = new BinaryNode("message", Map.of(
            "from", "120363@g.us",
            "participant", "12345@lid",
            "id", "S3"), List.of(StatusMessages.groupStatusMetaNode()));
        assertThat(StatusMessages.classify(groupMessage))
            .isEqualTo(StatusMessages.StatusKind.GROUP);

        BinaryNode channel = new BinaryNode("status", Map.of(
            "from", "120363@newsletter", "id", "S4"), null);
        assertThat(StatusMessages.classify(channel))
            .isEqualTo(StatusMessages.StatusKind.CHANNEL);
    }

    @Test
    void decodedPersonalStatusIsNotGroup() throws Exception {
        BinaryNode stanza = new BinaryNode("status", Map.of(
            "from", "status@broadcast",
            "participant", "12345@lid",
            "id", "S1",
            "t", "123"), null);
        MessageReceiver.Decoded decoded = MessageReceiver.decode(stanza, null, null);
        assertThat(decoded.isPersonalStatus()).isTrue();
        assertThat(decoded.groupJid()).isNull();
        assertThat(decoded.chatJid()).isEqualTo("status@broadcast");
        assertThat(decoded.senderJid()).isEqualTo("12345@lid");
    }
}
