package id.jawa.feature.call;

import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Hkdf;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class CallMedia {

    private CallMedia() {}

    public interface EncodedAudioCodec {
        byte[] encode(short[] pcm16kMono960);
        short[] decode(byte[] frame);
    }

    public interface Listener {
        default void onReady(Endpoint endpoint) {}
        default void onFrame(byte[] frame, int sequence, long timestamp, int ssrc) {}
        default void onRtcp(byte[] packet) {}
        default void onAllocateError(int code, String reason) {}
        default void onError(Throwable error) {}
    }

    public record Participant(int pid, String jid) {}

    public record Endpoint(String relayId, String relayName, String tokenId,
                           String authTokenId, String domainName, int c2rRtt,
                           boolean fna, String protocol, InetAddress address,
                           int port, byte[] blob) {
        public boolean ipv4() {
            return address != null && address.getAddress().length == 4;
        }
        public InetSocketAddress socketAddress() {
            return new InetSocketAddress(address, port);
        }
    }

    public record Relay(String callId, String creator, String uuid, int selfPid,
                        int peerPid, List<Participant> participants,
                        Map<String, byte[]> tokens,
                        Map<String, byte[]> authTokens, byte[] key,
                        byte[] hbhKey, List<Endpoint> endpoints,
                        int warpMiTagLength, byte[] connId) {
        public Relay {
            participants = participants == null ? List.of() : List.copyOf(participants);
            tokens = tokens == null ? Map.of() : Map.copyOf(tokens);
            authTokens = authTokens == null ? Map.of() : Map.copyOf(authTokens);
            endpoints = endpoints == null ? List.of() : List.copyOf(endpoints);
        }

        public byte[] tokenFor(Endpoint endpoint) {
            byte[] token = tokens.get(endpoint.tokenId());
            if (token != null) return token;
            return tokens.values().stream().findFirst().orElse(null);
        }

        public byte[] authTokenFor(Endpoint endpoint) {
            byte[] token = authTokens.get(endpoint.authTokenId());
            if (token != null) return token;
            if (endpoint.authTokenId() == null && authTokens.size() == 1) {
                return authTokens.values().stream().findFirst().orElse(null);
            }
            return null;
        }

        public boolean hasAuthToken(Endpoint endpoint) {
            byte[] token = authTokenFor(endpoint);
            return token != null && token.length > 0;
        }

        public List<Endpoint> ipv4Endpoints() {
            return endpoints.stream().filter(Endpoint::ipv4).toList();
        }
    }

    public static Relay parseRelay(BinaryNode node) {
        if (node == null) return null;
        BinaryNode relay = "relay".equals(node.tag()) ? node : node.child("relay");
        if (relay == null) {
            for (BinaryNode child : node.childrenList()) {
                Relay found = parseRelay(child);
                if (found != null) return found;
            }
            return null;
        }
        List<Participant> participants = new ArrayList<>();
        Map<String, byte[]> tokens = new LinkedHashMap<>();
        Map<String, byte[]> authTokens = new LinkedHashMap<>();
        List<Endpoint> endpoints = new ArrayList<>();
        byte[] key = null;
        byte[] hbhKey = null;
        byte[] connId = null;
        int warp = 4;
        for (BinaryNode child : relay.childrenList()) {
            switch (child.tag()) {
                case "participant" -> participants.add(new Participant(
                    parseInt(child.attr("pid"), -1), child.attr("jid")));
                case "token" -> tokens.put(child.attr("id", "0"), bytes(child));
                case "auth_token" -> authTokens.put(child.attr("id", "0"), bytes(child));
                case "key" -> key = bytes(child);
                case "hbh_key" -> hbhKey = bytes(child);
                case "conn_id" -> connId = bytes(child);
                case "warp_mi_tag_len" -> warp = parseInt(text(child), 4);
                case "te", "te2" -> {
                    Endpoint endpoint = parseEndpoint(child);
                    if (endpoint != null) endpoints.add(endpoint);
                }
                default -> {}
            }
        }
        return new Relay(relay.attr("call-id"), relay.attr("call-creator"),
            relay.attr("uuid"), parseInt(relay.attr("self_pid"), 1),
            parseInt(relay.attr("peer_pid"), 0), participants, tokens,
            authTokens, key, hbhKey, endpoints, warp, connId);
    }

    private static Endpoint parseEndpoint(BinaryNode node) {
        byte[] blob = bytes(node);
        InetAddress address = null;
        int port = parseInt(node.attr("port"), 0);
        try {
            if (blob != null && blob.length == 6) {
                address = InetAddress.getByAddress(Arrays.copyOfRange(blob, 0, 4));
                port = u16(blob, 4);
            } else if (blob != null && blob.length == 18) {
                address = InetAddress.getByAddress(Arrays.copyOfRange(blob, 0, 16));
                port = u16(blob, 16);
            } else if (node.attr("addr") != null) {
                String addr = node.attr("addr");
                int colon = addr.lastIndexOf(':');
                if (colon > 0 && addr.indexOf(':') == colon) {
                    port = parseInt(addr.substring(colon + 1), port);
                    addr = addr.substring(0, colon);
                }
                address = InetAddress.getByName(addr);
            }
        } catch (Exception ignored) {}
        if (address == null || port <= 0) return null;
        return new Endpoint(node.attr("relay_id"), node.attr("relay_name"),
            node.attr("token_id"), node.attr("auth_token_id"),
            node.attr("domain_name"), parseInt(node.attr("c2r_rtt"), 0),
            "1".equals(node.attr("is_fna")), node.attr("protocol"),
            address, port, blob);
    }

    private static byte[] bytes(BinaryNode node) {
        try {
            byte[] value = node.bytesContent();
            return value == null ? null : value.clone();
        } catch (IllegalStateException e) {
            String text = node.textContent();
            return text == null ? null : text.getBytes(StandardCharsets.UTF_8);
        }
    }

    private static String text(BinaryNode node) {
        byte[] value = bytes(node);
        return value == null ? null : new String(value, StandardCharsets.UTF_8).trim();
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static String qualifiedLid(String jid) {
        if (jid == null) return null;
        String user = jid;
        String server = "lid";
        int at = jid.indexOf('@');
        if (at >= 0) {
            user = jid.substring(0, at);
            server = jid.substring(at + 1);
        }
        if (!user.contains(":")) user = user + ":0";
        return user + "@" + server;
    }

    public static int ssrc(String callId, int slot, String deviceLid) {
        byte[] salt = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(slot).array();
        byte[] out = Hkdf.derive(callId.getBytes(StandardCharsets.UTF_8), salt,
            qualifiedLid(deviceLid).getBytes(StandardCharsets.UTF_8), 4);
        return ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    public static byte[] streamSubscription(String callId, String selfLid) {
        int[] slots = {0, 1, 4, 2, 3, 5, 7, 8, 6};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int index = 0;
        for (int participant = 0; participant < 3; participant++) {
            for (int stream = 0; stream < 3; stream++) {
                ByteArrayOutputStream entry = new ByteArrayOutputStream();
                if (participant != 0) {
                    entry.write(0x08);
                    writeVarint(entry, participant);
                }
                if (stream != 0) {
                    entry.write(0x10);
                    writeVarint(entry, stream);
                }
                entry.write(0x18);
                writeVarint(entry, Integer.toUnsignedLong(
                    ssrc(callId, slots[index++], selfLid)));
                out.write(0x0a);
                writeVarint(out, entry.size());
                out.writeBytes(entry.toByteArray());
            }
        }
        return out.toByteArray();
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        long remaining = value;
        do {
            int current = (int) (remaining & 0x7f);
            remaining >>>= 7;
            out.write(remaining == 0 ? current : current | 0x80);
        } while (remaining != 0);
    }

    public static byte[] connectionId(Relay relay, Endpoint endpoint) {
        if (relay.connId() != null && relay.connId().length == 8) {
            return relay.connId().clone();
        }
        byte[] out = new byte[8];
        out[1] = 1;
        if (endpoint.ipv4()) {
            int port = endpoint.port() ^ 0x2112;
            out[2] = (byte) (port >>> 8);
            out[3] = (byte) port;
            byte[] ip = endpoint.address().getAddress();
            int cookie = 0x2112a442;
            for (int i = 0; i < 4; i++) {
                out[4 + i] = (byte) (ip[i] ^ (cookie >>> (24 - i * 8)));
            }
            return out;
        }
        out[2] = 0x2c;
        out[3] = (byte) 0x84;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(
                (endpoint.address().getHostAddress() + ":" + endpoint.port())
                    .getBytes(StandardCharsets.UTF_8));
            System.arraycopy(hash, 0, out, 4, 4);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return out;
    }

    public static final class Stun {
        public static final int ALLOCATE = 0x0003;
        public static final int ALLOCATE_SUCCESS = 0x0103;
        public static final int ALLOCATE_ERROR = 0x0113;
        public static final int BINDING = 0x0001;
        public static final int BINDING_SUCCESS = 0x0101;
        public static final int KEEPALIVE = 0x0801;
        public static final int KEEPALIVE_RESPONSE = 0x0802;
        private static final int MAGIC = 0x2112a442;

        public record Message(int type, byte[] transactionId,
                              Map<Integer, byte[]> attributes, byte[] raw) {
            public byte[] attribute(int type) {
                return attributes.get(type);
            }
            public int errorCode() {
                byte[] value = attribute(0x0009);
                if (value == null || value.length < 4) return 0;
                return (value[2] & 0x07) * 100 + (value[3] & 0xff);
            }
            public String errorReason() {
                byte[] value = attribute(0x0009);
                if (value == null || value.length <= 4) return "";
                return new String(value, 4, value.length - 4, StandardCharsets.UTF_8);
            }
        }

        private Stun() {}

        public static boolean isStun(byte[] packet) {
            return packet != null && packet.length >= 20
                && (packet[0] & 0xc0) == 0
                && ByteBuffer.wrap(packet).getInt(4) == MAGIC;
        }

        public static Message parse(byte[] packet) {
            if (!isStun(packet)) return null;
            int type = u16(packet, 0);
            int length = u16(packet, 2);
            if (20 + length > packet.length) return null;
            byte[] txid = Arrays.copyOfRange(packet, 8, 20);
            Map<Integer, byte[]> attrs = new LinkedHashMap<>();
            int pos = 20;
            int end = 20 + length;
            while (pos + 4 <= end) {
                int attrType = u16(packet, pos);
                int attrLength = u16(packet, pos + 2);
                pos += 4;
                if (pos + attrLength > end) return null;
                attrs.put(attrType, Arrays.copyOfRange(packet, pos, pos + attrLength));
                pos += attrLength + ((4 - attrLength % 4) % 4);
            }
            return new Message(type, txid, attrs,
                Arrays.copyOf(packet, 20 + length));
        }

        public static byte[] allocate(byte[] token, byte[] subscription,
                                      byte[] connId, byte[] key) {
            List<byte[]> attrs = new ArrayList<>();
            attrs.add(attribute(0x4000, token));
            if (subscription != null && subscription.length > 0) {
                attrs.add(attribute(0x4024, subscription));
            }
            attrs.add(attribute(0x0016, connId));
            return build(ALLOCATE, Bytes.random(12), attrs, key);
        }

        public static byte[] bindingSuccess(byte[] txid, byte[] key) {
            return build(BINDING_SUCCESS, txid, List.of(), key);
        }

        public static byte[] keepalive() {
            return build(KEEPALIVE, Bytes.random(12), List.of(), null);
        }

        public static boolean verify(Message message, byte[] key) {
            if (message == null || key == null) return false;
            byte[] raw = message.raw();
            byte[] mi = message.attribute(0x0008);
            if (mi == null || mi.length != 20 || raw.length < 44) return false;
            int miOffset = raw.length - 24;
            if (u16(raw, miOffset) != 0x0008 || u16(raw, miOffset + 2) != 20) {
                return false;
            }
            byte[] expected = hmacSha1(key, Arrays.copyOf(raw, miOffset));
            return MessageDigest.isEqual(expected, mi);
        }

        private static byte[] build(int type, byte[] txid,
                                    List<byte[]> attrs, byte[] key) {
            int length = attrs.stream().mapToInt(a -> a.length).sum();
            if (key != null) length += 24;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            write16(out, type);
            write16(out, length);
            write32(out, MAGIC);
            out.writeBytes(txid);
            for (byte[] attr : attrs) out.writeBytes(attr);
            if (key != null) {
                byte[] mi = hmacSha1(key, out.toByteArray());
                out.writeBytes(attribute(0x0008, mi));
            }
            return out.toByteArray();
        }

        private static byte[] attribute(int type, byte[] value) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            write16(out, type);
            write16(out, value.length);
            out.writeBytes(value);
            int pad = (4 - value.length % 4) % 4;
            for (int i = 0; i < pad; i++) out.write(0);
            return out.toByteArray();
        }
    }

    public static final class Srtp {
        private final byte[] cipherKey;
        private final byte[] authKey;
        private final byte[] salt;
        private final byte[] rtcpCipherKey;
        private final byte[] rtcpAuthKey;
        private final byte[] rtcpSalt;
        private final int tagLength;

        public Srtp(byte[] callKey, String senderLid) {
            this(callKey, senderLid, 4);
        }

        public Srtp(byte[] callKey, String senderLid, int tagLength) {
            Objects.requireNonNull(callKey);
            if (callKey.length < 32) {
                throw new IllegalArgumentException("call key must be at least 32 bytes");
            }
            byte[] master = Hkdf.derive(Arrays.copyOf(callKey, 32), new byte[32],
                qualifiedLid(senderLid).getBytes(StandardCharsets.UTF_8), 46);
            byte[] masterKey = Arrays.copyOfRange(master, 0, 16);
            byte[] masterSalt = Arrays.copyOfRange(master, 16, 30);
            cipherKey = prf(masterKey, masterSalt, 0, 16);
            authKey = prf(masterKey, masterSalt, 1, 20);
            salt = prf(masterKey, masterSalt, 2, 14);
            rtcpCipherKey = prf(masterKey, masterSalt, 3, 16);
            rtcpAuthKey = prf(masterKey, masterSalt, 4, 20);
            rtcpSalt = prf(masterKey, masterSalt, 5, 14);
            this.tagLength = tagLength <= 0 ? 4 : tagLength;
        }

        public byte[] protectRtp(byte[] packet, long roc) {
            int headerLength = rtpHeaderLength(packet);
            byte[] encrypted = packet.clone();
            byte[] payload = aesCtr(cipherKey, iv(salt, ssrcOf(packet),
                (roc << 16) | sequenceOf(packet)),
                Arrays.copyOfRange(packet, headerLength, packet.length));
            System.arraycopy(payload, 0, encrypted, headerLength, payload.length);
            byte[] tagInput = Bytes.concat(encrypted, be32(roc));
            byte[] tag = Arrays.copyOf(hmacSha1(authKey, tagInput), tagLength);
            return Bytes.concat(encrypted, tag);
        }

        public byte[] unprotectRtp(byte[] packet, long roc) {
            if (packet.length <= tagLength) return null;
            byte[] body = Arrays.copyOf(packet, packet.length - tagLength);
            byte[] tag = Arrays.copyOfRange(packet, packet.length - tagLength,
                packet.length);
            byte[] expected = Arrays.copyOf(
                hmacSha1(authKey, Bytes.concat(body, be32(roc))), tagLength);
            if (!MessageDigest.isEqual(expected, tag)) return null;
            int headerLength = rtpHeaderLength(body);
            if (headerLength > body.length) return null;
            byte[] plain = body.clone();
            byte[] payload = aesCtr(cipherKey, iv(salt, ssrcOf(body),
                (roc << 16) | sequenceOf(body)),
                Arrays.copyOfRange(body, headerLength, body.length));
            System.arraycopy(payload, 0, plain, headerLength, payload.length);
            return plain;
        }

        public byte[] protectRtcp(byte[] packet, long index) {
            byte[] encrypted = packet.clone();
            byte[] payload = aesCtr(rtcpCipherKey,
                iv(rtcpSalt, rtcpSsrcOf(packet), index),
                Arrays.copyOfRange(packet, 8, packet.length));
            System.arraycopy(payload, 0, encrypted, 8, payload.length);
            byte[] trailer = be32(0x80000000L | index);
            byte[] tag = Arrays.copyOf(
                hmacSha1(rtcpAuthKey, Bytes.concat(encrypted, trailer)), 10);
            return Bytes.concat(encrypted, trailer, tag);
        }

        public byte[] unprotectRtcp(byte[] packet) {
            if (packet.length < 8 + 4 + 10) return null;
            byte[] body = Arrays.copyOf(packet, packet.length - 14);
            byte[] trailer = Arrays.copyOfRange(packet, packet.length - 14,
                packet.length - 10);
            byte[] tag = Arrays.copyOfRange(packet, packet.length - 10, packet.length);
            byte[] expected = Arrays.copyOf(
                hmacSha1(rtcpAuthKey, Bytes.concat(body, trailer)), 10);
            if (!MessageDigest.isEqual(expected, tag)) return null;
            long index = Integer.toUnsignedLong(
                ByteBuffer.wrap(trailer).getInt()) & 0x7fffffffL;
            byte[] plain = body.clone();
            byte[] payload = aesCtr(rtcpCipherKey,
                iv(rtcpSalt, rtcpSsrcOf(body), index),
                Arrays.copyOfRange(body, 8, body.length));
            System.arraycopy(payload, 0, plain, 8, payload.length);
            return plain;
        }

        public static int sequenceOf(byte[] packet) {
            return u16(packet, 2);
        }

        public static int ssrcOf(byte[] packet) {
            return ByteBuffer.wrap(packet).getInt(8);
        }

        public static int rtcpSsrcOf(byte[] packet) {
            return ByteBuffer.wrap(packet).getInt(4);
        }

        public static int rtpHeaderLength(byte[] packet) {
            int length = 12 + (packet[0] & 0x0f) * 4;
            if ((packet[0] & 0x10) != 0 && packet.length >= length + 4) {
                length += 4 + u16(packet, length + 2) * 4;
            }
            return length;
        }

        private static byte[] prf(byte[] masterKey, byte[] masterSalt,
                                  int label, int length) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int counter = 0;
            while (out.size() < length) {
                byte[] block = new byte[16];
                System.arraycopy(masterSalt, 0, block, 0, 14);
                block[7] ^= (byte) label;
                block[14] = (byte) (counter >>> 8);
                block[15] = (byte) counter;
                out.writeBytes(aesBlock(masterKey, block));
                counter++;
            }
            return Arrays.copyOf(out.toByteArray(), length);
        }

        private static byte[] iv(byte[] salt, int ssrc, long index) {
            byte[] iv = new byte[16];
            System.arraycopy(salt, 0, iv, 0, 14);
            ByteBuffer buffer = ByteBuffer.wrap(iv);
            buffer.putInt(4, buffer.getInt(4) ^ ssrc);
            buffer.putInt(10, buffer.getInt(10) ^ (int) index);
            return iv;
        }
    }

    public static byte[] rtpPacket(int ssrc, int sequence, long timestamp,
                                   byte[] frame) {
        ByteBuffer packet = ByteBuffer.allocate(16 + frame.length);
        packet.put((byte) 0x90);
        packet.put((byte) 120);
        packet.putShort((short) sequence);
        packet.putInt((int) timestamp);
        packet.putInt(ssrc);
        packet.putInt(0xdebe0000);
        packet.put(frame);
        return packet.array();
    }

    public static byte[] rtcpSdes(int ssrc) {
        byte[] cname = ("jawa-" + String.format("%08x", ssrc))
            .getBytes(StandardCharsets.UTF_8);
        int length = 8 + 2 + cname.length + 1;
        int padded = (length + 3) / 4 * 4;
        ByteBuffer packet = ByteBuffer.allocate(padded);
        packet.put((byte) 0x81);
        packet.put((byte) 202);
        packet.putShort((short) (padded / 4 - 1));
        packet.putInt(ssrc);
        packet.put((byte) 1);
        packet.put((byte) cname.length);
        packet.put(cname);
        return packet.array();
    }

    public static byte[] rtcpTransportFeedback(int ssrc, long nextIndex) {
        ByteBuffer packet = ByteBuffer.allocate(12);
        packet.put((byte) 0x81);
        packet.put((byte) 208);
        packet.putShort((short) 2);
        packet.putInt(ssrc);
        packet.putInt((int) nextIndex);
        return packet.array();
    }

    public static byte[] rtcpStreamHello(int ssrc) {
        ByteBuffer packet = ByteBuffer.allocate(8);
        packet.put((byte) 0x81);
        packet.put((byte) 209);
        packet.putShort((short) 1);
        packet.putInt(ssrc);
        return packet.array();
    }

    public static byte[] rtcpApplicationFeedback(int ssrc) {
        ByteBuffer packet = ByteBuffer.allocate(20);
        packet.put((byte) 0x8f);
        packet.put((byte) 206);
        packet.putShort((short) 4);
        packet.putInt(ssrc);
        packet.putInt(ssrc);
        return packet.array();
    }

    public interface Transport extends AutoCloseable {
        void send(byte[] packet) throws Exception;
        void setReceiver(java.util.function.Consumer<byte[]> receiver);
        @Override void close();
    }

    public static final class UdpTransport implements Transport {
        private final DatagramSocket socket;
        private final InetSocketAddress remote;
        private volatile java.util.function.Consumer<byte[]> receiver;
        private volatile boolean closed;

        public UdpTransport(Endpoint endpoint) throws Exception {
            socket = new DatagramSocket();
            remote = endpoint.socketAddress();
            Thread thread = new Thread(this::receiveLoop, "jawa-call-udp");
            thread.setDaemon(true);
            thread.start();
        }

        private void receiveLoop() {
            byte[] buffer = new byte[2048];
            while (!closed) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    socket.receive(packet);
                    var current = receiver;
                    if (current != null) {
                        current.accept(Arrays.copyOf(packet.getData(), packet.getLength()));
                    }
                } catch (Exception e) {
                    if (!closed && receiver != null) {
                        Thread.onSpinWait();
                    }
                }
            }
        }

        @Override
        public void send(byte[] packet) throws Exception {
            socket.send(new DatagramPacket(packet, packet.length, remote));
        }

        @Override
        public void setReceiver(java.util.function.Consumer<byte[]> receiver) {
            this.receiver = receiver;
        }

        @Override
        public void close() {
            closed = true;
            socket.close();
        }
    }

    public static final class Session implements AutoCloseable {
        private final String callId;
        private final String selfLid;
        private volatile String peerLid;
        private final byte[] callKey;
        private final Relay relay;
        private final Endpoint endpoint;
        private final Transport transport;
        private final Listener listener;
        private final Srtp uplink;
        private volatile Srtp downlink;
        private final int uplinkSsrc;
        private final AtomicInteger sequence = new AtomicInteger(1);
        private final AtomicLong timestamp = new AtomicLong(
            Bytes.random(2)[0] & 0x7f);
        private final AtomicLong roc = new AtomicLong();
        private final AtomicLong rtcpIndex = new AtomicLong(1);
        private final AtomicInteger sentFrames = new AtomicInteger();
        private final AtomicBoolean ready = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final ScheduledExecutorService scheduler =
            Executors.newScheduledThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "jawa-call-media");
                thread.setDaemon(true);
                return thread;
            });
        private final Map<Integer, long[]> rocState = new ConcurrentHashMap<>();
        private volatile long lastPacketAt;
        private volatile long allocateSentAt;
        private volatile long rttMs = 30;

        public Session(String callId, String selfLid, String peerLid,
                       byte[] callKey, Relay relay, Endpoint endpoint,
                       Transport transport, Listener listener) {
            this.callId = Objects.requireNonNull(callId);
            this.selfLid = qualifiedLid(selfLid);
            this.peerLid = qualifiedLid(peerLid);
            this.callKey = callKey.clone();
            this.relay = Objects.requireNonNull(relay);
            this.endpoint = Objects.requireNonNull(endpoint);
            this.transport = Objects.requireNonNull(transport);
            this.listener = listener == null ? new Listener() {} : listener;
            uplink = new Srtp(callKey, this.selfLid, relay.warpMiTagLength());
            downlink = new Srtp(callKey, this.peerLid, relay.warpMiTagLength());
            uplinkSsrc = ssrc(callId, 0, this.selfLid);
        }

        public static Session udp(String callId, String selfLid, String peerLid,
                                  byte[] callKey, Relay relay,
                                  Listener listener) throws Exception {
            Endpoint endpoint = relay.ipv4Endpoints().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no IPv4 relay endpoint"));
            return new Session(callId, selfLid, peerLid, callKey, relay,
                endpoint, new UdpTransport(endpoint), listener);
        }

        public static Session open(String callId, String selfLid, String peerLid,
                                   byte[] callKey, Relay relay,
                                   Listener listener) throws Exception {
            Endpoint endpoint = relay.ipv4Endpoints().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no IPv4 relay endpoint"));
            Transport transport = relay.hasAuthToken(endpoint)
                ? new CallDataChannel(relay, endpoint)
                : new UdpTransport(endpoint);
            return new Session(callId, selfLid, peerLid, callKey, relay,
                endpoint, transport, listener);
        }

        public Endpoint endpoint() {
            return endpoint;
        }

        public boolean ready() {
            return ready.get();
        }

        public long rttMs() {
            return rttMs;
        }

        public int uplinkSsrc() {
            return uplinkSsrc;
        }

        public void updatePeer(String peerLid) {
            this.peerLid = qualifiedLid(peerLid);
            downlink = new Srtp(callKey, this.peerLid, relay.warpMiTagLength());
        }

        public void start() {
            transport.setReceiver(this::onPacket);
            scheduler.scheduleAtFixedRate(this::allocateQuietly, 0, 500,
                TimeUnit.MILLISECONDS);
        }

        private void allocateQuietly() {
            if (closed.get() || ready.get()) return;
            try {
                allocateSentAt = System.currentTimeMillis();
                transport.send(Stun.allocate(relay.tokenFor(endpoint),
                    streamSubscription(callId, selfLid),
                    connectionId(relay, endpoint), relay.key()));
            } catch (Exception e) {
                listener.onError(e);
            }
        }

        private void becomeReady() {
            if (!ready.compareAndSet(false, true)) return;
            if (allocateSentAt > 0) {
                rttMs = Math.max(1, System.currentTimeMillis() - allocateSentAt);
            }
            scheduler.scheduleAtFixedRate(() -> {
                if (closed.get()) return;
                try {
                    transport.send(Stun.keepalive());
                } catch (Exception e) {
                    listener.onError(e);
                }
            }, 0, 1100, TimeUnit.MILLISECONDS);
            listener.onReady(endpoint);
        }

        public void sendFrame(byte[] frame) throws Exception {
            if (closed.get()) throw new IllegalStateException("call media closed");
            int count = sentFrames.incrementAndGet();
            if (count == 1) sendRtcp(rtcpSdes(uplinkSsrc));
            int seq = sequence.getAndIncrement() & 0xffff;
            if (seq == 0 && count > 1) roc.incrementAndGet();
            long ts = timestamp.getAndAdd(2880);
            byte[] packet = rtpPacket(uplinkSsrc, seq, ts, frame);
            transport.send(uplink.protectRtp(packet, roc.get()));
            if (count == 1 || count % 8 == 0) {
                sendRtcp(rtcpTransportFeedback(uplinkSsrc,
                    (roc.get() << 16) | (sequence.get() & 0xffff)));
            }
            if (count == 4) sendRtcp(rtcpStreamHello(uplinkSsrc));
            if (count % 25 == 0) sendRtcp(rtcpApplicationFeedback(uplinkSsrc));
        }

        public void sendPcm(short[] pcm, EncodedAudioCodec codec) throws Exception {
            sendFrame(codec.encode(pcm));
        }

        private void sendRtcp(byte[] packet) throws Exception {
            transport.send(uplink.protectRtcp(packet,
                rtcpIndex.getAndIncrement()));
        }

        private void onPacket(byte[] packet) {
            lastPacketAt = System.currentTimeMillis();
            try {
                if (Stun.isStun(packet)) {
                    onStun(Stun.parse(packet));
                    return;
                }
                if (packet.length < 12 || (packet[0] & 0xc0) != 0x80) return;
                int packetType = packet[1] & 0x7f;
                if (packetType >= 64 && packetType < 96) {
                    byte[] plain = downlink.unprotectRtcp(packet);
                    if (plain != null) listener.onRtcp(plain);
                    return;
                }
                int ssrc = Srtp.ssrcOf(packet);
                int seq = Srtp.sequenceOf(packet);
                long estimatedRoc = estimateRoc(ssrc, seq);
                byte[] plain = downlink.unprotectRtp(packet, estimatedRoc);
                if (plain == null && estimatedRoc != 0) {
                    plain = downlink.unprotectRtp(packet, 0);
                }
                if (plain == null) return;
                int header = Srtp.rtpHeaderLength(plain);
                if (header > plain.length) return;
                listener.onFrame(Arrays.copyOfRange(plain, header, plain.length),
                    seq, Integer.toUnsignedLong(ByteBuffer.wrap(plain).getInt(4)),
                    ssrc);
            } catch (Exception e) {
                listener.onError(e);
            }
        }

        private long estimateRoc(int ssrc, int seq) {
            long[] state = rocState.computeIfAbsent(ssrc, ignored -> new long[]{-1, 0});
            synchronized (state) {
                long highest = state[0];
                long rocValue = state[1];
                long candidate = rocValue;
                if (highest >= 0) {
                    int highestSeq = (int) (highest & 0xffff);
                    if (highestSeq < 0x8000 && seq > highestSeq + 0x8000) {
                        candidate = Math.max(0, rocValue - 1);
                    } else if (highestSeq >= 0x8000 && seq < highestSeq - 0x8000) {
                        candidate = rocValue + 1;
                    }
                }
                long index = (candidate << 16) | seq;
                if (index > highest) {
                    state[0] = index;
                    state[1] = candidate;
                }
                return candidate;
            }
        }

        private void onStun(Stun.Message message) throws Exception {
            if (message == null) return;
            switch (message.type()) {
                case Stun.ALLOCATE_SUCCESS, Stun.BINDING_SUCCESS -> becomeReady();
                case Stun.BINDING -> {
                    transport.send(Stun.bindingSuccess(
                        message.transactionId(), relay.key()));
                    becomeReady();
                }
                case Stun.ALLOCATE_ERROR -> listener.onAllocateError(
                    message.errorCode(), message.errorReason());
                default -> {}
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            scheduler.shutdownNow();
            transport.close();
        }
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static void write16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static void write32(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xff);
        out.write((value >>> 16) & 0xff);
        out.write((value >>> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static byte[] be32(long value) {
        return ByteBuffer.allocate(4).putInt((int) value).array();
    }

    private static byte[] hmacSha1(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] aesBlock(byte[] key, byte[] block) {
        try {
            Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            return cipher.doFinal(block);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] aesCtr(byte[] key, byte[] iv, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
