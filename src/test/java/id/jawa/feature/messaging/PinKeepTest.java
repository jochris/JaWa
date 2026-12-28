package id.jawa.feature.messaging;

import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PinKeepTest {

    @Test
    void buildsPinAndUnpin() {
        Wa.Message pin = MessageEncoder.pinInChatMessage(
            "123@g.us", "MSG1", "6281@s.whatsapp.net", false, true, 100L);
        assertThat(pin.getPinInChatMessage().getType())
            .isEqualTo(Wa.Message.PinInChatMessage.Type.PIN_FOR_ALL);
        assertThat(pin.getPinInChatMessage().getKey().getId()).isEqualTo("MSG1");
        assertThat(pin.getPinInChatMessage().getKey().getParticipant())
            .isEqualTo("6281@s.whatsapp.net");
        assertThat(pin.getPinInChatMessage().getSenderTimestampMs()).isEqualTo(100L);
        Wa.Message unpin = MessageEncoder.pinInChatMessage(
            "6281@s.whatsapp.net", "MSG1", null, true, false, 101L);
        assertThat(unpin.getPinInChatMessage().getType())
            .isEqualTo(Wa.Message.PinInChatMessage.Type.UNPIN_FOR_ALL);
        assertThat(unpin.getPinInChatMessage().getKey().getFromMe()).isTrue();
    }

    @Test
    void buildsKeepAndUnkeep() {
        Wa.Message keep = MessageEncoder.keepInChatMessage(
            "6281@s.whatsapp.net", "MSG2", null, false, true, 200L);
        assertThat(keep.getKeepInChatMessage().getKeepType())
            .isEqualTo(Wa.KeepType.KEEP_FOR_ALL);
        assertThat(keep.getKeepInChatMessage().getTimestampMs()).isEqualTo(200L);
        Wa.Message unkeep = MessageEncoder.keepInChatMessage(
            "6281@s.whatsapp.net", "MSG2", null, false, false, 201L);
        assertThat(unkeep.getKeepInChatMessage().getKeepType())
            .isEqualTo(Wa.KeepType.UNDO_KEEP_FOR_ALL);
    }
}
