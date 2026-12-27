package id.jawa.feature.call;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class CallAudio {

    public static final int SAMPLE_RATE = 16000;
    public static final int FRAME_MS = 60;
    public static final int FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000;

    private CallAudio() {}

    public enum FrameKind {
        MLOW,
        MLOW_RED,
        MLOW_CELT,
        OPUS_SILK,
        OPUS_HYBRID,
        OPUS_CELT,
        UNKNOWN
    }

    public static FrameKind classify(byte[] frame) {
        if (frame == null || frame.length == 0) return FrameKind.UNKNOWN;
        int toc = frame[0] & 0xff;
        if (toc == 0x50) return FrameKind.MLOW;
        if (toc == 0x86) return FrameKind.MLOW_RED;
        if (toc == 0xb8 || toc == 0x98) return FrameKind.MLOW_CELT;
        int config = toc >> 3;
        if (config < 12) return FrameKind.OPUS_SILK;
        if (config < 16) return FrameKind.OPUS_HYBRID;
        return FrameKind.OPUS_CELT;
    }

    public static boolean isMlow(byte[] frame) {
        FrameKind kind = classify(frame);
        return kind == FrameKind.MLOW || kind == FrameKind.MLOW_RED
            || kind == FrameKind.MLOW_CELT;
    }

    public static int frameDurationMs(byte[] frame) {
        FrameKind kind = classify(frame);
        if (kind == FrameKind.UNKNOWN) return 0;
        if (kind == FrameKind.MLOW || kind == FrameKind.MLOW_RED
                || kind == FrameKind.MLOW_CELT) {
            return FRAME_MS;
        }
        int config = (frame[0] & 0xff) >> 3;
        int base;
        if (config < 12) {
            base = switch (config % 4) {
                case 0 -> 10;
                case 1 -> 20;
                case 2 -> 40;
                default -> 60;
            };
        } else if (config < 16) {
            base = config % 2 == 0 ? 10 : 20;
        } else {
            base = switch (config % 4) {
                case 0 -> 2;
                case 1 -> 5;
                case 2 -> 10;
                default -> 20;
            };
        }
        int code = frame[0] & 0x03;
        int frames = switch (code) {
            case 0 -> 1;
            case 1, 2 -> 2;
            default -> frame.length > 1 ? frame[1] & 0x3f : 1;
        };
        return base * Math.max(1, frames);
    }

    public record Playout(short[] pcm, boolean concealed, int sequence) {}

    public static final class JitterBuffer {
        private final int capacityFrames;
        private final Map<Integer, short[]> frames = new HashMap<>();
        private int nextSequence = -1;
        private short[] lastPcm;
        private int concealedStreak;

        public JitterBuffer(int capacityFrames) {
            if (capacityFrames < 1) {
                throw new IllegalArgumentException("capacityFrames must be positive");
            }
            this.capacityFrames = capacityFrames;
        }

        public synchronized boolean offer(int sequence, short[] pcm) {
            Objects.requireNonNull(pcm);
            if (pcm.length != FRAME_SAMPLES) {
                throw new IllegalArgumentException(
                    "pcm must hold one " + FRAME_MS + " ms frame");
            }
            if (nextSequence < 0) nextSequence = sequence;
            int ahead = sequence - nextSequence;
            if (ahead < 0 || ahead >= capacityFrames) return false;
            frames.put(sequence, pcm.clone());
            return true;
        }

        public synchronized Playout poll() {
            if (nextSequence < 0) return null;
            int sequence = nextSequence++;
            short[] pcm = frames.remove(sequence);
            if (pcm != null) {
                lastPcm = pcm;
                concealedStreak = 0;
                return new Playout(pcm.clone(), false, sequence);
            }
            concealedStreak++;
            return new Playout(conceal(), true, sequence);
        }

        public synchronized int buffered() {
            return frames.size();
        }

        public synchronized void reset() {
            frames.clear();
            nextSequence = -1;
            lastPcm = null;
            concealedStreak = 0;
        }

        private short[] conceal() {
            short[] out = new short[FRAME_SAMPLES];
            if (lastPcm == null) return out;
            double gain = Math.pow(0.7, concealedStreak);
            for (int i = 0; i < FRAME_SAMPLES; i++) {
                out[i] = (short) Math.round(lastPcm[i] * gain);
            }
            return out;
        }
    }
}
