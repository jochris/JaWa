package id.jawa.feature.messaging;

import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import java.util.List;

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

    @Test
    void buildsContactsArray() {
        Wa.Message message = MessageEncoder.contactsArrayMessage(null, List.of(
            MessageEncoder.ContactCard.of("Nathan", "+62 812-3456"),
            MessageEncoder.ContactCard.of("Cheryl", "62813")));
        assertThat(message.getContactsArrayMessage().getDisplayName())
            .isEqualTo("2 contacts");
        assertThat(message.getContactsArrayMessage().getContactsList()).hasSize(2);
        assertThat(message.getContactsArrayMessage().getContacts(0).getVcard())
            .contains("waid=628123456");
        assertThatThrownBy(() -> MessageEncoder.contactsArrayMessage(
            null, List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildsGifAndPtv() {
        Wa.Message gif = MessageEncoder.videoMessage(
            "https://x/v", "/v", new byte[32], new byte[32], new byte[32],
            10L, "video/mp4", "cap", 3, 100, 100, true, false);
        assertThat(gif.getVideoMessage().getGifPlayback()).isTrue();
        Wa.Message ptv = MessageEncoder.videoMessage(
            "https://x/v", "/v", new byte[32], new byte[32], new byte[32],
            10L, "video/mp4", "cap", 3, 100, 100, false, true);
        assertThat(ptv.hasPtvMessage()).isTrue();
        assertThat(ptv.getPtvMessage().hasCaption()).isFalse();
        assertThat(ptv.getPtvMessage().getSeconds()).isEqualTo(3);
    }
}
