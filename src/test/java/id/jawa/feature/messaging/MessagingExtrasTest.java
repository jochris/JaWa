package id.jawa.feature.messaging;

import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingExtrasTest {

    @Test
    void buildsLiveLocation() {
        Wa.Message message = MessageEncoder.liveLocationMessage(
            new MessageEncoder.LiveLocation(-2.9761, 104.7754, 12, 1.5f,
                370, "Di jalan", 3L, 60, new byte[] {1, 2}));
        Wa.Message.LiveLocationMessage live = message.getLiveLocationMessage();
        assertThat(live.getDegreesLatitude()).isEqualTo(-2.9761);
        assertThat(live.getAccuracyInMeters()).isEqualTo(12);
        assertThat(live.getDegreesClockwiseFromMagneticNorth()).isEqualTo(10);
        assertThat(live.getCaption()).isEqualTo("Di jalan");
        assertThat(live.getSequenceNumber()).isEqualTo(3L);
        assertThat(live.getTimeOffset()).isEqualTo(60);
        assertThatThrownBy(() -> MessageEncoder.liveLocationMessage(
            new MessageEncoder.LiveLocation(91, 0, null, 0L)))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
