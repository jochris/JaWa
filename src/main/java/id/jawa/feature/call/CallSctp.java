package id.jawa.feature.call;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.zip.CRC32C;

public final class CallSctp {

    public static final int PORT = 5000;
    public static final int CHANNEL_ID = 0;
    public static final int PPID_BINARY = 53;

    static final int DATA = 0;
    static final int INIT = 1;
    static final int INIT_ACK = 2;
    static final int SACK = 3;
    static final int HEARTBEAT = 4;
    static final int HEARTBEAT_ACK = 5;
    static final int ABORT = 6;
    static final int SHUTDOWN = 7;
    static final int SHUTDOWN_ACK = 8;
    static final int ERROR = 9;
    static final int COOKIE_ECHO = 10;
    static final int COOKIE_ACK = 11;
    static final int SHUTDOWN_COMPLETE = 14;
    static final int FORWARD_TSN = 192;

    private CallSctp() {}

    public interface PacketIo {
        void send(byte[] packet) throws Exception;
    }

    public record Chunk(int type, int flags, byte[] value) {}

    public static byte[] packet(int sourcePort, int destPort, int verificationTag,
                                Chunk... chunks) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write16(out, sourcePort);
        write16(out, destPort);
        write32(out, verificationTag);
        write32(out, 0);
        for (Chunk chunk : chunks) {
            out.write(chunk.type());
            out.write(chunk.flags());
            write16(out, chunk.value().length + 4);
            out.writeBytes(chunk.value());
            int pad = (4 - chunk.value().length % 4) % 4;
            for (int i = 0; i < pad; i++) out.write(0);
        }
        byte[] bytes = out.toByteArray();
        CRC32C crc = new CRC32C();
        crc.update(bytes);
        long value = crc.getValue();
        bytes[8] = (byte) value;
        bytes[9] = (byte) (value >>> 8);
        bytes[10] = (byte) (value >>> 16);
        bytes[11] = (byte) (value >>> 24);
        return bytes;
    }

    public static boolean checksumValid(byte[] packet) {
        if (packet == null || packet.length < 12) return false;
        byte[] copy = packet.clone();
        Arrays.fill(copy, 8, 12, (byte) 0);
        CRC32C crc = new CRC32C();
        crc.update(copy);
        long value = crc.getValue();
        return (packet[8] & 0xff) == (value & 0xff)
            && (packet[9] & 0xff) == ((value >>> 8) & 0xff)
            && (packet[10] & 0xff) == ((value >>> 16) & 0xff)
            && (packet[11] & 0xff) == ((value >>> 24) & 0xff);
    }

    public static final class Association {
        private final PacketIo io;
        private final Consumer<byte[]> receiver;
        private final Runnable onOpen;
        private final int localTag;
        private final int initialTsn;
        private final AtomicInteger nextTsn;
        private final AtomicInteger peerTag = new AtomicInteger();
        private final AtomicLong cumulativeTsn = new AtomicLong(-1);
        private final AtomicBoolean open = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile byte[] cookie;

        public Association(PacketIo io, Consumer<byte[]> receiver, Runnable onOpen) {
            this.io = io;
            this.receiver = receiver == null ? packet -> {} : receiver;
            this.onOpen = onOpen == null ? () -> {} : onOpen;
            localTag = randomNonZero();
            initialTsn = (int) (Math.random() * Integer.MAX_VALUE);
            nextTsn = new AtomicInteger(initialTsn);
        }

        public boolean open() {
            return open.get();
        }

        public void start() throws Exception {
            ByteArrayOutputStream value = new ByteArrayOutputStream();
            write32(value, localTag);
            write32(value, 262144);
            write16(value, 1024);
            write16(value, 1024);
            write32(value, initialTsn);
            write16(value, 0xc000);
            write16(value, 4);
            io.send(packet(PORT, PORT, 0, new Chunk(INIT, 0, value.toByteArray())));
        }

        public void send(byte[] payload) throws Exception {
            if (closed.get()) throw new IllegalStateException("sctp closed");
            if (!open.get()) throw new IllegalStateException("sctp not open");
            ByteArrayOutputStream value = new ByteArrayOutputStream();
            write32(value, nextTsn.getAndIncrement());
            write16(value, CHANNEL_ID);
            write16(value, 0);
            write32(value, PPID_BINARY);
            value.writeBytes(payload);
            io.send(packet(PORT, PORT, peerTag.get(),
                new Chunk(DATA, 0x07, value.toByteArray())));
        }

        public void onPacket(byte[] packet) throws Exception {
            if (closed.get() || !checksumValid(packet)) return;
            int pos = 12;
            while (pos + 4 <= packet.length) {
                int type = packet[pos] & 0xff;
                int flags = packet[pos + 1] & 0xff;
                int length = u16(packet, pos + 2);
                if (length < 4 || pos + length > packet.length) return;
                byte[] value = Arrays.copyOfRange(packet, pos + 4, pos + length);
                onChunk(type, flags, value);
                pos += length + ((4 - length % 4) % 4);
            }
        }

        private void onChunk(int type, int flags, byte[] value) throws Exception {
            switch (type) {
                case INIT -> onInit(value);
                case INIT_ACK -> onInitAck(value);
                case COOKIE_ECHO -> {
                    sendChunk(COOKIE_ACK, 0, new byte[0]);
                    becomeOpen();
                }
                case COOKIE_ACK -> becomeOpen();
                case DATA -> onData(flags, value);
                case HEARTBEAT -> sendChunk(HEARTBEAT_ACK, 0, value);
                case SHUTDOWN -> sendChunk(SHUTDOWN_ACK, 0, new byte[0]);
                case SHUTDOWN_ACK -> sendChunk(SHUTDOWN_COMPLETE, 0, new byte[0]);
                case FORWARD_TSN -> {
                    if (value.length >= 4) {
                        cumulativeTsn.set(Integer.toUnsignedLong(
                            ByteBuffer.wrap(value).getInt()));
                        sendSack();
                    }
                }
                default -> {}
            }
        }

        private void onInit(byte[] value) throws Exception {
            if (value.length < 16) return;
            peerTag.set(ByteBuffer.wrap(value).getInt(0));
            int peerTsn = ByteBuffer.wrap(value).getInt(12);
            cumulativeTsn.set(Integer.toUnsignedLong(peerTsn - 1));
            byte[] stateCookie = new byte[32];
            ByteBuffer.wrap(stateCookie).putInt(0, localTag)
                .putInt(4, peerTag.get()).putInt(8, peerTsn);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            write32(out, localTag);
            write32(out, 262144);
            write16(out, 1024);
            write16(out, 1024);
            write32(out, initialTsn);
            write16(out, 7);
            write16(out, stateCookie.length + 4);
            out.writeBytes(stateCookie);
            int pad = (4 - stateCookie.length % 4) % 4;
            for (int i = 0; i < pad; i++) out.write(0);
            write16(out, 0xc000);
            write16(out, 4);
            io.send(packet(PORT, PORT, peerTag.get(),
                new Chunk(INIT_ACK, 0, out.toByteArray())));
        }

        private void onInitAck(byte[] value) throws Exception {
            if (value.length < 16) return;
            peerTag.set(ByteBuffer.wrap(value).getInt(0));
            int peerTsn = ByteBuffer.wrap(value).getInt(12);
            cumulativeTsn.set(Integer.toUnsignedLong(peerTsn - 1));
            cookie = parameter(value, 16, 7);
            if (cookie == null) return;
            io.send(packet(PORT, PORT, peerTag.get(),
                new Chunk(COOKIE_ECHO, 0, cookie)));
        }

        private void onData(int flags, byte[] value) throws Exception {
            if (value.length < 12) return;
            long tsn = Integer.toUnsignedLong(ByteBuffer.wrap(value).getInt(0));
            int stream = u16(value, 4);
            int ppid = ByteBuffer.wrap(value).getInt(8);
            if (tsn > cumulativeTsn.get()) cumulativeTsn.set(tsn);
            sendSack();
            if (stream == CHANNEL_ID && ppid == PPID_BINARY
                    && (flags & 0x03) == 0x03) {
                receiver.accept(Arrays.copyOfRange(value, 12, value.length));
            }
        }

        private void sendSack() throws Exception {
            ByteArrayOutputStream value = new ByteArrayOutputStream();
            write32(value, (int) cumulativeTsn.get());
            write32(value, 262144);
            write16(value, 0);
            write16(value, 0);
            sendChunk(SACK, 0, value.toByteArray());
        }

        private void sendChunk(int type, int flags, byte[] value) throws Exception {
            io.send(packet(PORT, PORT, peerTag.get(),
                new Chunk(type, flags, value)));
        }

        private void becomeOpen() {
            if (open.compareAndSet(false, true)) onOpen.run();
        }

        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            if (open.get()) {
                try {
                    sendChunk(ABORT, 0, new byte[0]);
                } catch (Exception ignored) {}
            }
        }
    }

    private static byte[] parameter(byte[] value, int offset, int wanted) {
        int pos = offset;
        while (pos + 4 <= value.length) {
            int type = u16(value, pos);
            int length = u16(value, pos + 2);
            if (length < 4 || pos + length > value.length) return null;
            if (type == wanted) {
                return Arrays.copyOfRange(value, pos + 4, pos + length);
            }
            pos += length + ((4 - length % 4) % 4);
        }
        return null;
    }

    private static int randomNonZero() {
        int value;
        do {
            value = (int) (Math.random() * Integer.MAX_VALUE);
        } while (value == 0);
        return value;
    }

    static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    static void write16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }

    static void write32(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xff);
        out.write((value >>> 16) & 0xff);
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }
}
