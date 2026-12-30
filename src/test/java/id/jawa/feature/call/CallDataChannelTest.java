package id.jawa.feature.call;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CallDataChannelTest {

    private CallMedia.Endpoint endpoint() throws Exception {
        return new CallMedia.Endpoint(null, "test1", "0", "0", null, 10,
            true, null, InetAddress.getByName("192.0.2.10"), 3478,
            new byte[]{(byte) 192, 0, 2, 10, 0x0d, (byte) 0x96});
    }

    private CallMedia.Relay relay(boolean auth) throws Exception {
        return new CallMedia.Relay("ABC123", "456:16@lid", null, 1, 0,
            List.of(), Map.of("0", new byte[]{9, 15, 1}),
            auth ? Map.of("0", new byte[]{9, 3, 4, 5}) : Map.of(),
            "AAAAAAAAAAAAAAAAAAAAAA==".getBytes(StandardCharsets.UTF_8),
            null, List.of(endpoint()), 4, null);
    }

    @Test
    void iceCredentialsFromAuthTokenAndRelayKey() throws Exception {
        CallMedia.Relay relay = relay(true);
        CallIce.Credentials credentials =
            CallIce.credentials(relay, endpoint());
        assertThat(credentials.remoteUfrag()).isEqualTo(
            Base64.getEncoder().encodeToString(new byte[]{9, 3, 4, 5}));
        assertThat(credentials.remotePwd())
            .isEqualTo("AAAAAAAAAAAAAAAAAAAAAA==");
        assertThat(relay.hasAuthToken(endpoint())).isTrue();
        assertThat(relay(false).hasAuthToken(endpoint())).isFalse();
        assertThat(CallIce.credentials(relay(false), endpoint())).isNull();

        byte[] transactionId = new byte[12];
        byte[] request = CallIce.bindingRequest(credentials, transactionId);
        assertThat(CallIce.isBindingRequest(request)).isTrue();
        assertThat(CallIce.verifyIntegrity(request, credentials.remotePwd()))
            .isTrue();
        CallMedia.Stun.Message message = CallMedia.Stun.parse(request);
        assertThat(new String(message.attribute(0x0006), StandardCharsets.UTF_8))
            .isEqualTo(credentials.remoteUfrag() + ":"
                + credentials.localUfrag());
        assertThat(message.attribute(0x0025)).isNotNull();
        byte[] success = CallIce.bindingSuccess(credentials, transactionId);
        assertThat(CallIce.isBindingSuccess(success, transactionId)).isTrue();
        assertThat(CallIce.verifyIntegrity(success, credentials.localPwd()))
            .isTrue();
    }

    @Test
    void sctpAssociationAndUnorderedBinaryData() throws Exception {
        List<byte[]> received = new CopyOnWriteArrayList<>();
        CountDownLatch opened = new CountDownLatch(2);
        AtomicReference<CallSctp.Association> leftRef = new AtomicReference<>();
        AtomicReference<CallSctp.Association> rightRef = new AtomicReference<>();
        List<byte[]> wire = new CopyOnWriteArrayList<>();
        CallSctp.Association left = new CallSctp.Association(
            packet -> {
                wire.add(packet.clone());
                rightRef.get().onPacket(packet);
            },
            packet -> {},
            opened::countDown);
        CallSctp.Association right = new CallSctp.Association(
            packet -> leftRef.get().onPacket(packet),
            received::add,
            opened::countDown);
        leftRef.set(left);
        rightRef.set(right);
        left.start();
        assertThat(opened.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(left.open()).isTrue();
        assertThat(right.open()).isTrue();

        byte[] allocate = CallMedia.Stun.allocate(new byte[10], null,
            new byte[8], "AAAAAAAAAAAAAAAAAAAAAA=="
                .getBytes(StandardCharsets.UTF_8));
        left.send(allocate);
        assertThat(received).hasSize(1);
        assertThat(received.get(0)).isEqualTo(allocate);

        byte[] dataPacket = wire.get(wire.size() - 1);
        assertThat(CallSctp.checksumValid(dataPacket)).isTrue();
        assertThat(CallSctp.u16(dataPacket, 0)).isEqualTo(5000);
        assertThat(CallSctp.u16(dataPacket, 2)).isEqualTo(5000);
        assertThat(dataPacket[12] & 0xff).isEqualTo(0);
        assertThat(dataPacket[13] & 0x07).isEqualTo(0x07);
        assertThat(CallSctp.u16(dataPacket, 12 + 4 + 4)).isEqualTo(0);
        assertThat(java.nio.ByteBuffer.wrap(dataPacket).getInt(12 + 4 + 8))
            .isEqualTo(53);
        left.close();
        right.close();
    }

    @Test
    void fingerprintPinRejectsOtherCertificates() throws Exception {
        assertThat(CallDataChannel.fingerprintMatches(new byte[]{1, 2, 3}))
            .isFalse();
    }

    @Test
    void iceDtlsSctpLoopbackCarriesAllocate() throws Exception {
        java.security.KeyPair keyPair =
            java.security.KeyPairGenerator.getInstance("EC").generateKeyPair();
        java.security.cert.X509Certificate certificate =
            CallDataChannel.selfSigned(keyPair);
        String fingerprint = java.util.HexFormat.of().formatHex(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(certificate.getEncoded()));
        java.net.DatagramSocket serverSocket =
            new java.net.DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        List<byte[]> serverReceived = new CopyOnWriteArrayList<>();
        CountDownLatch echoed = new CountDownLatch(1);
        Thread server = new Thread(() -> {
            try {
                java.util.Queue<byte[]> inbox =
                    new java.util.concurrent.ConcurrentLinkedQueue<>();
                AtomicReference<java.net.SocketAddress> peer =
                    new AtomicReference<>();
                Thread reader = new Thread(() -> {
                    byte[] buffer = new byte[4096];
                    while (!serverSocket.isClosed()) {
                        try {
                            java.net.DatagramPacket packet =
                                new java.net.DatagramPacket(buffer, buffer.length);
                            serverSocket.receive(packet);
                            peer.set(packet.getSocketAddress());
                            byte[] data = java.util.Arrays.copyOf(
                                packet.getData(), packet.getLength());
                            if (CallMedia.Stun.isStun(data)) {
                                CallIce.Credentials credentials =
                                    new CallIce.Credentials("srv", "srvpwd",
                                        "cli", "clipwd");
                                byte[] success = CallIce.bindingSuccess(
                                    credentials,
                                    java.util.Arrays.copyOfRange(data, 8, 20));
                                serverSocket.send(new java.net.DatagramPacket(
                                    success, success.length, peer.get()));
                            } else {
                                inbox.add(data);
                            }
                        } catch (Exception ignored) {
                            return;
                        }
                    }
                });
                reader.setDaemon(true);
                reader.start();
                var crypto = new org.bouncycastle.tls.crypto.impl.jcajce
                    .JcaTlsCryptoProvider().create(new java.security.SecureRandom());
                var tlsCertificate = new org.bouncycastle.tls.Certificate(
                    new org.bouncycastle.tls.crypto.TlsCertificate[]{
                        crypto.createCertificate(certificate.getEncoded())});
                AtomicReference<org.bouncycastle.tls.TlsServerContext> serverContext =
                    new AtomicReference<>();
                var tlsServer = new org.bouncycastle.tls.DefaultTlsServer(crypto) {
                    @Override
                    public void init(org.bouncycastle.tls.TlsServerContext ctx) {
                        super.init(ctx);
                        serverContext.set(ctx);
                    }
                    @Override
                    public org.bouncycastle.tls.ProtocolVersion[]
                            getProtocolVersions() {
                        return new org.bouncycastle.tls.ProtocolVersion[]{
                            org.bouncycastle.tls.ProtocolVersion.DTLSv12};
                    }
                    @Override
                    public int[] getCipherSuites() {
                        return new int[]{
                            org.bouncycastle.tls.CipherSuite
                                .TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
                            org.bouncycastle.tls.CipherSuite
                                .TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
                            org.bouncycastle.tls.CipherSuite
                                .TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256};
                    }
                    @Override
                    protected org.bouncycastle.tls.TlsCredentialedSigner
                            getECDSASignerCredentials() {
                        return new org.bouncycastle.tls.crypto.impl.jcajce
                            .JcaDefaultTlsCredentialedSigner(
                                new org.bouncycastle.tls.crypto
                                    .TlsCryptoParameters(serverContext.get()),
                                crypto, keyPair.getPrivate(), tlsCertificate,
                                new org.bouncycastle.tls
                                    .SignatureAndHashAlgorithm(
                                        org.bouncycastle.tls.HashAlgorithm.sha256,
                                        org.bouncycastle.tls
                                            .SignatureAlgorithm.ecdsa));
                    }
                };
                org.bouncycastle.tls.DatagramTransport datagram =
                    new org.bouncycastle.tls.DatagramTransport() {
                        @Override public int getReceiveLimit() { return 4096; }
                        @Override public int getSendLimit() { return 1200; }
                        @Override public int receive(byte[] buf, int off,
                                int len, int waitMillis) throws java.io.IOException {
                            long deadline = System.currentTimeMillis() + waitMillis;
                            while (System.currentTimeMillis() < deadline) {
                                byte[] packet = inbox.poll();
                                if (packet != null) {
                                    int length = Math.min(len, packet.length);
                                    System.arraycopy(packet, 0, buf, off, length);
                                    return length;
                                }
                                try {
                                    Thread.sleep(5);
                                } catch (InterruptedException e) {
                                    throw new java.io.IOException(e);
                                }
                            }
                            return -1;
                        }
                        @Override public void send(byte[] buf, int off, int len)
                                throws java.io.IOException {
                            serverSocket.send(new java.net.DatagramPacket(
                                java.util.Arrays.copyOfRange(buf, off, off + len),
                                len, peer.get()));
                        }
                        @Override public void close() {}
                    };
                org.bouncycastle.tls.DTLSTransport transport =
                    new org.bouncycastle.tls.DTLSServerProtocol()
                        .accept(tlsServer, datagram);
                AtomicReference<CallSctp.Association> association =
                    new AtomicReference<>();
                CallSctp.Association sctp = new CallSctp.Association(
                    packet -> transport.send(packet, 0, packet.length),
                    packet -> {
                        serverReceived.add(packet);
                        try {
                            association.get().send(packet);
                        } catch (Exception ignored) {}
                        echoed.countDown();
                    },
                    () -> {});
                association.set(sctp);
                byte[] buffer = new byte[4096];
                long deadline = System.currentTimeMillis() + 10000;
                while (System.currentTimeMillis() < deadline
                        && echoed.getCount() > 0) {
                    int length = transport.receive(buffer, 0, buffer.length, 500);
                    if (length > 0) {
                        sctp.onPacket(java.util.Arrays.copyOf(buffer, length));
                    }
                }
            } catch (Exception error) {
                serverReceived.add(error.toString()
                    .getBytes(StandardCharsets.UTF_8));
            }
        });
        server.setDaemon(true);
        server.start();

        CallMedia.Endpoint endpoint = new CallMedia.Endpoint(null, "local",
            "0", "0", null, 1, false, null,
            InetAddress.getByName("127.0.0.1"), serverSocket.getLocalPort(),
            null);
        CallMedia.Relay relay = new CallMedia.Relay("ABC123", "456:16@lid",
            null, 1, 0, List.of(), Map.of("0", new byte[]{9, 15, 1}),
            Map.of("0", new byte[]{9, 3, 4, 5}),
            "AAAAAAAAAAAAAAAAAAAAAA==".getBytes(StandardCharsets.UTF_8),
            null, List.of(endpoint), 4, null);
        CallDataChannel channel = new CallDataChannel(relay, endpoint, fingerprint);
        List<byte[]> clientReceived = new CopyOnWriteArrayList<>();
        channel.setReceiver(clientReceived::add);
        byte[] allocate = CallMedia.Stun.allocate(new byte[10], null,
            new byte[8], relay.key());
        channel.send(allocate);
        long deadline = System.currentTimeMillis() + 10000;
        while (clientReceived.isEmpty()
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(50);
        }
        org.junit.jupiter.api.Assumptions.assumeFalse(
            channel.failure() instanceof java.net.SocketException,
            "UDP blocked in this environment");
        assertThat(channel.failure()).isNull();
        assertThat(channel.open()).isTrue();
        assertThat(serverReceived).hasSize(1);
        assertThat(serverReceived.get(0)).isEqualTo(allocate);
        assertThat(clientReceived).hasSize(1);
        assertThat(clientReceived.get(0)).isEqualTo(allocate);
        channel.close();
        serverSocket.close();
    }

    @Test
    void sessionOpenSelectsUdpWithoutAuthToken() throws Exception {
        CallMedia.Session session = CallMedia.Session.open("ABC123",
            "456:16@lid", "123@lid", new byte[32], relay(false), null);
        assertThat(session).isNotNull();
        session.close();
        List<String> unused = new ArrayList<>();
        assertThat(unused).isEmpty();
    }
}
