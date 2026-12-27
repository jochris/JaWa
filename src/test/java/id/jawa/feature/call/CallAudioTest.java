package id.jawa.feature.call;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallAudioTest {

    @Test
    void classifiesMlowAndOpusTocs() {
        assertThat(CallAudio.classify(new byte[] {0x50, 1}))
            .isEqualTo(CallAudio.FrameKind.MLOW);
        assertThat(CallAudio.classify(new byte[] {(byte) 0x86, 1}))
            .isEqualTo(CallAudio.FrameKind.MLOW_RED);
        assertThat(CallAudio.classify(new byte[] {(byte) 0xb8, 1}))
            .isEqualTo(CallAudio.FrameKind.MLOW_CELT);
        assertThat(CallAudio.classify(new byte[] {(byte) 0x98, 1}))
            .isEqualTo(CallAudio.FrameKind.MLOW_CELT);
        assertThat(CallAudio.isMlow(new byte[] {0x50})).isTrue();
        assertThat(CallAudio.classify(new byte[0]))
            .isEqualTo(CallAudio.FrameKind.UNKNOWN);
        assertThat(CallAudio.classify(null))
            .isEqualTo(CallAudio.FrameKind.UNKNOWN);
    }

    @Test
    void opusTocRoutingAndDurations() {
        assertThat(CallAudio.classify(new byte[] {0x08}))
            .isEqualTo(CallAudio.FrameKind.OPUS_SILK);
        assertThat(CallAudio.classify(new byte[] {0x60}))
            .isEqualTo(CallAudio.FrameKind.OPUS_HYBRID);
        assertThat(CallAudio.classify(new byte[] {(byte) 0xc0}))
            .isEqualTo(CallAudio.FrameKind.OPUS_CELT);
        assertThat(CallAudio.frameDurationMs(new byte[] {0x50})).isEqualTo(60);
        assertThat(CallAudio.frameDurationMs(new byte[] {(byte) 0x86}))
            .isEqualTo(60);
        assertThat(CallAudio.frameDurationMs(new byte[] {0x18})).isEqualTo(60);
        assertThat(CallAudio.frameDurationMs(new byte[] {(byte) 0xf8}))
            .isEqualTo(20);
        assertThat(CallAudio.frameDurationMs(new byte[0])).isZero();
    }

    @Test
    void jitterBufferReordersAndConcealsGaps() {
        CallAudio.JitterBuffer buffer = new CallAudio.JitterBuffer(4);
        short[] first = filled(1000);
        short[] third = filled(3000);
        assertThat(buffer.offer(10, first)).isTrue();
        assertThat(buffer.offer(12, third)).isTrue();
        assertThat(buffer.offer(9, filled(500))).isFalse();
        assertThat(buffer.offer(14, filled(500))).isFalse();

        CallAudio.Playout one = buffer.poll();
        assertThat(one.sequence()).isEqualTo(10);
        assertThat(one.concealed()).isFalse();
        assertThat(one.pcm()[0]).isEqualTo((short) 1000);

        CallAudio.Playout gap = buffer.poll();
        assertThat(gap.sequence()).isEqualTo(11);
        assertThat(gap.concealed()).isTrue();
        assertThat(gap.pcm()[0]).isEqualTo((short) 700);

        CallAudio.Playout three = buffer.poll();
        assertThat(three.sequence()).isEqualTo(12);
        assertThat(three.concealed()).isFalse();
        assertThat(three.pcm()[0]).isEqualTo((short) 3000);
    }

    @Test
    void jitterBufferValidatesFrameSizeAndResets() {
        CallAudio.JitterBuffer buffer = new CallAudio.JitterBuffer(2);
        assertThat(buffer.poll()).isNull();
        assertThatThrownBy(() -> buffer.offer(1, new short[10]))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(buffer.offer(5, filled(100))).isTrue();
        buffer.reset();
        assertThat(buffer.buffered()).isZero();
        assertThat(buffer.poll()).isNull();
    }

    private static short[] filled(int value) {
        short[] pcm = new short[CallAudio.FRAME_SAMPLES];
        java.util.Arrays.fill(pcm, (short) value);
        return pcm;
    }
}
