package id.jawa.feature.messaging;

import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForwardTest {

    @Test
    void forwardsConversationAsExtendedText() {
        Wa.Message forwarded = MessageEncoder.forwarded(
            MessageEncoder.text("halo"));
        assertThat(forwarded.getExtendedTextMessage().getText()).isEqualTo("halo");
        assertThat(forwarded.getExtendedTextMessage().getContextInfo()
            .getIsForwarded()).isTrue();
        assertThat(forwarded.getExtendedTextMessage().getContextInfo()
            .getForwardingScore()).isEqualTo(1);
    }

    @Test
    void incrementsScoreAndClearsQuote() {
        Wa.Message source = Wa.Message.newBuilder().setImageMessage(
            Wa.Message.ImageMessage.newBuilder().setCaption("foto")
                .setContextInfo(Wa.ContextInfo.newBuilder()
                    .setIsForwarded(true).setForwardingScore(4)
                    .setStanzaId("OLD").setParticipant("6281@s.whatsapp.net")
                    .setQuotedMessage(MessageEncoder.text("kutip")))).build();
        Wa.Message forwarded = MessageEncoder.forwarded(source);
        Wa.ContextInfo ctx = forwarded.getImageMessage().getContextInfo();
        assertThat(ctx.getForwardingScore()).isEqualTo(5);
        assertThat(ctx.hasStanzaId()).isFalse();
        assertThat(ctx.hasQuotedMessage()).isFalse();
        assertThat(forwarded.getImageMessage().getCaption()).isEqualTo("foto");
    }

    @Test
    void rejectsProtocolMessage() {
        Wa.Message protocol = Wa.Message.newBuilder().setProtocolMessage(
            Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type.REVOKE)).build();
        assertThatThrownBy(() -> MessageEncoder.forwarded(protocol))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
