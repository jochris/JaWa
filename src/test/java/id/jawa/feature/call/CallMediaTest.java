package id.jawa.feature.call;

import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CallMediaTest {

    @Test
    void parseRelayAck() throws Exception {
        byte[] token = new byte[]{9, 15, 1, 2, 3};
        byte[] endpoint = new byte[]{(byte) 192, 0, 2, 10, 0x0d, (byte) 0x98};
        BinaryNode relay = new BinaryNode("relay", Map.of(
            "call-id", "ABC", "call-creator", "456:16@lid",
            "self_pid", "1", "peer_pid", "0"), List.of(
            new BinaryNode("participant", Map.of("pid", "0", "jid", "123@lid"), null),
            new BinaryNode("token", Map.of("id", "0"), token),
            new BinaryNode("auth_token", Map.of("id", "0"), new byte[]{9, 3, 4}),
            new BinaryNode("key", Map.of(),
                "AAAAAAAAAAAAAAAAAAAAAA==".getBytes(StandardCharsets.UTF_8)),
            new BinaryNode("te2", Map.of(
                "relay_name", "test1", "token_id", "0", "auth_token_id", "0",
                "c2r_rtt", "13", "is_fna", "1"), endpoint)));
        BinaryNode ack = new BinaryNode("ack", Map.of(
            "class", "call", "type", "offer", "id", "s1"), List.of(relay));
        CallMedia.Relay parsed = CallMedia.parseRelay(ack);
        assertThat(parsed.callId()).isEqualTo("ABC");
        assertThat(parsed.participants()).hasSize(1);
        assertThat(parsed.ipv4Endpoints()).hasSize(1);
        assertThat(parsed.ipv4Endpoints().get(0).address())
            .isEqualTo(InetAddress.getByName("192.0.2.10"));
        assertThat(parsed.ipv4Endpoints().get(0).port()).isEqualTo(3480);
        assertThat(parsed.tokenFor(parsed.ipv4Endpoints().get(0))).isEqualTo(token);
        assertThat(CallMedia.connectionId(parsed, parsed.ipv4Endpoints().get(0)))
            .hasSize(8);
    }

    @Test
    void stunAllocateShapeAndIntegrity() {
        byte[] key = "AAAAAAAAAAAAAAAAAAAAAA==".getBytes(StandardCharsets.UTF_8);
        byte[] subscription = CallMedia.streamSubscription("ABC123", "456:16@lid");
        assertThat(subscription.length).isGreaterThan(80);
        byte[] packet = CallMedia.Stun.allocate(new byte[193], subscription,
            new byte[8], key);
        CallMedia.Stun.Message message = CallMedia.Stun.parse(packet);
        assertThat(message.type()).isEqualTo(CallMedia.Stun.ALLOCATE);
        assertThat(message.attribute(0x4000)).hasSize(193);
        assertThat(message.attribute(0x4024)).isEqualTo(subscription);
        assertThat(message.attribute(0x0016)).hasSize(8);
        assertThat(CallMedia.Stun.verify(message, key)).isTrue();
        byte[] keepalive = CallMedia.Stun.keepalive();
        assertThat(CallMedia.Stun.parse(keepalive).type())
            .isEqualTo(CallMedia.Stun.KEEPALIVE);
    }

    @Test
    void srtpAndSrtcpRoundtrip() {
        byte[] callKey = new byte[32];
        for (int i = 0; i < callKey.length; i++) callKey[i] = (byte) i;
        CallMedia.Srtp sender = new CallMedia.Srtp(callKey, "456:16@lid");
        CallMedia.Srtp receiver = new CallMedia.Srtp(callKey, "456:16@lid");
        int ssrc = CallMedia.ssrc("ABC123", 0, "456:16@lid");
        byte[] frame = new byte[]{0x50, 1, 2, 3, 4, 5};
        byte[] packet = CallMedia.rtpPacket(ssrc, 1, 2880, frame);
        byte[] wire = sender.protectRtp(packet, 0);
        assertThat(wire).hasSize(packet.length + 4);
        assertThat(receiver.unprotectRtp(wire, 0)).isEqualTo(packet);
        wire[wire.length - 1] ^= 1;
        assertThat(receiver.unprotectRtp(wire, 0)).isNull();

        byte[] rtcp = CallMedia.rtcpSdes(ssrc);
        byte[] rtcpWire = sender.protectRtcp(rtcp, 1);
        assertThat(rtcpWire).hasSize(rtcp.length + 14);
        assertThat(receiver.unprotectRtcp(rtcpWire)).isEqualTo(rtcp);
    }

    @Test
    void sessionAllocateAndFrameOverFakeTransport() throws Exception {
        byte[] key = "AAAAAAAAAAAAAAAAAAAAAA==".getBytes(StandardCharsets.UTF_8);
        CallMedia.Endpoint endpoint = new CallMedia.Endpoint(null, "test1",
            "0", "0", null, 10, true, null,
            InetAddress.getByName("192.0.2.10"), 3480,
            new byte[]{(byte) 192, 0, 2, 10, 0x0d, (byte) 0x98});
        CallMedia.Relay relay = new CallMedia.Relay("ABC123", "456:16@lid",
            null, 1, 0, List.of(), Map.of("0", new byte[]{9, 15, 1}),
            Map.of(), key, null, List.of(endpoint), 4, null);
        List<byte[]> sent = new CopyOnWriteArrayList<>();
        AtomicReference<java.util.function.Consumer<byte[]>> receiver =
            new AtomicReference<>();
        CallMedia.Transport transport = new CallMedia.Transport() {
            @Override public void send(byte[] packet) {
                sent.add(packet.clone());
            }
            @Override public void setReceiver(
                    java.util.function.Consumer<byte[]> current) {
                receiver.set(current);
            }
            @Override public void close() {}
        };
        CountDownLatch ready = new CountDownLatch(1);
        byte[] callKey = new byte[32];
        CallMedia.Session session = new CallMedia.Session("ABC123",
            "456:16@lid", "123@lid", callKey, relay, endpoint, transport,
            new CallMedia.Listener() {
                @Override public void onReady(CallMedia.Endpoint readyEndpoint) {
                    ready.countDown();
                }
            });
        session.start();
        Thread.sleep(100);
        assertThat(sent).isNotEmpty();
        assertThat(CallMedia.Stun.parse(sent.get(0)).type())
            .isEqualTo(CallMedia.Stun.ALLOCATE);
        byte[] success = CallMedia.Stun.bindingSuccess(new byte[12], key);
        byte[] allocateSuccess = success.clone();
        allocateSuccess[0] = 0x01;
        allocateSuccess[1] = 0x03;
        receiver.get().accept(allocateSuccess);
        assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
        session.sendFrame(new byte[]{0x50, 1, 2, 3});
        assertThat(sent.stream().anyMatch(packet ->
            packet.length > 16 && (packet[0] & 0xff) == 0x90
                && (packet[1] & 0x7f) == 120)).isTrue();
        session.close();
    }

    @Test
    void relayLatencyEncoding() throws Exception {
        CallMedia.Endpoint endpoint = new CallMedia.Endpoint(null, "test1",
            "0", "0", null, 10, true, null,
            InetAddress.getByName("192.0.2.10"), 3480,
            new byte[]{(byte) 192, 0, 2, 10, 0x0d, (byte) 0x98});
        BinaryNode stanza = CallSignaling.relayLatency("s1", "123@lid",
            "ABC123", "456:16@lid", endpoint, 30, List.of("123@lid"));
        BinaryNode action = stanza.child("relaylatency");
        assertThat(action.child("te").attr("latency")).isEqualTo("33554462");
        assertThat(action.child("te").attr("relay_name")).isEqualTo("test1");
        assertThat(action.child("destination").children("to")).hasSize(1);
    }
}
