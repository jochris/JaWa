package id.jawa.feature.call;

import id.jawa.protocol.crypto.Bytes;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.tls.Certificate;
import org.bouncycastle.tls.CertificateRequest;
import org.bouncycastle.tls.CipherSuite;
import org.bouncycastle.tls.DTLSClientProtocol;
import org.bouncycastle.tls.DTLSTransport;
import org.bouncycastle.tls.DatagramTransport;
import org.bouncycastle.tls.DefaultTlsClient;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.SignatureAndHashAlgorithm;
import org.bouncycastle.tls.TlsAuthentication;
import org.bouncycastle.tls.TlsClientContext;
import org.bouncycastle.tls.TlsCredentials;
import org.bouncycastle.tls.TlsServerCertificate;
import org.bouncycastle.tls.crypto.impl.jcajce.JcaDefaultTlsCredentialedSigner;
import org.bouncycastle.tls.crypto.impl.jcajce.JcaTlsCrypto;
import org.bouncycastle.tls.crypto.impl.jcajce.JcaTlsCryptoProvider;

import java.io.IOException;
import java.math.BigInteger;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Date;
import java.util.HexFormat;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class CallDataChannel implements CallMedia.Transport {

    static final String RELAY_FINGERPRINT =
        "f9ca0c98a3cc71d642ce5ae253d21520d31bbad857a4f0afbe0bfbf36b0ca068";

    private final DatagramSocket socket;
    private final InetSocketAddress remote;
    private final CallIce.Credentials credentials;
    private final Queue<byte[]> dtlsInbox = new ConcurrentLinkedQueue<>();
    private final Queue<byte[]> pending = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingBytes = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Consumer<byte[]> receiver;
    private volatile CallSctp.Association sctp;
    private volatile DTLSTransport dtls;
    private volatile boolean iceReady;
    private volatile Throwable failure;
    private final String expectedFingerprint;

    public CallDataChannel(CallMedia.Relay relay, CallMedia.Endpoint endpoint)
            throws Exception {
        this(relay, endpoint, RELAY_FINGERPRINT);
    }

    CallDataChannel(CallMedia.Relay relay, CallMedia.Endpoint endpoint,
                    String expectedFingerprint) throws Exception {
        this.expectedFingerprint = expectedFingerprint;
        credentials = CallIce.credentials(relay, endpoint);
        if (credentials == null) {
            throw new IllegalStateException("relay has no auth_token");
        }
        socket = new DatagramSocket();
        remote = endpoint.socketAddress();
        Thread thread = new Thread(this::run, "jawa-call-datachannel");
        thread.setDaemon(true);
        thread.start();
    }

    public Throwable failure() {
        return failure;
    }

    public boolean open() {
        CallSctp.Association current = sctp;
        return current != null && current.open();
    }

    @Override
    public void send(byte[] packet) throws Exception {
        if (closed.get()) throw new IllegalStateException("datachannel closed");
        CallSctp.Association current = sctp;
        if (current != null && current.open()) {
            current.send(packet);
            return;
        }
        pending.add(packet.clone());
        int total = pendingBytes.addAndGet(packet.length);
        while (total > 262144) {
            byte[] dropped = pending.poll();
            if (dropped == null) break;
            total = pendingBytes.addAndGet(-dropped.length);
        }
    }

    @Override
    public void setReceiver(Consumer<byte[]> receiver) {
        this.receiver = receiver;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        CallSctp.Association current = sctp;
        if (current != null) current.close();
        DTLSTransport currentDtls = dtls;
        if (currentDtls != null) {
            try {
                currentDtls.close();
            } catch (Exception ignored) {}
        }
        socket.close();
    }

    private void run() {
        try {
            Thread reader = new Thread(this::readUdp, "jawa-call-udp-read");
            reader.setDaemon(true);
            reader.start();
            iceCheck();
            DTLSTransport transport = handshake();
            dtls = transport;
            sctp = new CallSctp.Association(
                packet -> transport.send(packet, 0, packet.length),
                packet -> {
                    Consumer<byte[]> current = receiver;
                    if (current != null) current.accept(packet);
                },
                this::flushPending);
            sctp.start();
            byte[] buffer = new byte[4096];
            while (!closed.get()) {
                int length = transport.receive(buffer, 0, buffer.length, 1000);
                if (length > 0) {
                    sctp.onPacket(Arrays.copyOf(buffer, length));
                }
            }
        } catch (Throwable error) {
            if (!closed.get()) failure = error;
        }
    }

    private void flushPending() {
        byte[] packet;
        while ((packet = pending.poll()) != null) {
            pendingBytes.addAndGet(-packet.length);
            try {
                sctp.send(packet);
            } catch (Exception error) {
                failure = error;
                return;
            }
        }
    }

    private void iceCheck() throws Exception {
        byte[] transactionId = Bytes.random(12);
        byte[] request = CallIce.bindingRequest(credentials, transactionId);
        long deadline = System.currentTimeMillis() + 10000;
        while (!closed.get() && !iceReady
                && System.currentTimeMillis() < deadline) {
            sendUdp(request);
            Thread.sleep(200);
        }
        if (!iceReady) throw new IOException("ice binding timed out");
    }

    private void readUdp() {
        byte[] buffer = new byte[4096];
        while (!closed.get()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
                if (CallMedia.Stun.isStun(data)) {
                    onIce(data);
                } else if (data.length > 0
                        && (data[0] & 0xff) >= 20 && (data[0] & 0xff) <= 64) {
                    dtlsInbox.add(data);
                }
            } catch (Exception error) {
                if (!closed.get()) {
                    failure = error;
                    return;
                }
            }
        }
    }

    private void onIce(byte[] packet) throws Exception {
        if (CallIce.isBindingRequest(packet)) {
            byte[] transactionId = Arrays.copyOfRange(packet, 8, 20);
            sendUdp(CallIce.bindingSuccess(credentials, transactionId));
            iceReady = true;
        } else if (CallIce.isBindingSuccess(packet, null)) {
            iceReady = true;
        }
    }

    private void sendUdp(byte[] packet) throws Exception {
        socket.send(new DatagramPacket(packet, packet.length, remote));
    }

    private DTLSTransport handshake() throws Exception {
        JcaTlsCrypto crypto = new JcaTlsCryptoProvider()
            .create(new SecureRandom());
        KeyPair keyPair = KeyPairGenerator.getInstance("EC").generateKeyPair();
        X509Certificate certificate = selfSigned(keyPair);
        Certificate tlsCertificate = new Certificate(new org.bouncycastle.tls.crypto.TlsCertificate[]{
            crypto.createCertificate(certificate.getEncoded())});
        RelayTlsClient client = new RelayTlsClient(crypto, keyPair, tlsCertificate,
            expectedFingerprint);
        DatagramTransport datagram = new DatagramTransport() {
            @Override public int getReceiveLimit() {
                return 4096;
            }
            @Override public int getSendLimit() {
                return 1200;
            }
            @Override public int receive(byte[] buf, int off, int len,
                                         int waitMillis) throws IOException {
                long deadline = System.currentTimeMillis() + waitMillis;
                while (!closed.get()) {
                    byte[] packet = dtlsInbox.poll();
                    if (packet != null) {
                        int length = Math.min(len, packet.length);
                        System.arraycopy(packet, 0, buf, off, length);
                        return length;
                    }
                    if (System.currentTimeMillis() >= deadline) return -1;
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException(e);
                    }
                }
                throw new IOException("datachannel closed");
            }
            @Override public void send(byte[] buf, int off, int len)
                    throws IOException {
                try {
                    sendUdp(Arrays.copyOfRange(buf, off, off + len));
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }
            @Override public void close() {}
        };
        return new DTLSClientProtocol().connect(client, datagram);
    }

    static X509Certificate selfSigned(KeyPair keyPair) throws Exception {
        X500Name name = new X500Name("CN=jawa");
        Date start = new Date(System.currentTimeMillis() - 86400000L);
        Date end = new Date(System.currentTimeMillis() + 365L * 86400000L);
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(System.currentTimeMillis()),
            start, end, name, keyPair.getPublic());
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withECDSA")
            .build(keyPair.getPrivate());
        return new org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
            .getCertificate(builder.build(signer));
    }

    static boolean fingerprintMatches(byte[] certificateEncoded) throws Exception {
        return fingerprintMatches(certificateEncoded, RELAY_FINGERPRINT);
    }

    static boolean fingerprintMatches(byte[] certificateEncoded,
                                      String expected) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
            .digest(certificateEncoded);
        return HexFormat.of().formatHex(digest).equals(expected);
    }

    private static final class RelayTlsClient extends DefaultTlsClient {
        private final JcaTlsCrypto crypto;
        private final KeyPair keyPair;
        private final Certificate certificate;
        private final String expectedFingerprint;
        private TlsClientContext context;

        RelayTlsClient(JcaTlsCrypto crypto, KeyPair keyPair,
                       Certificate certificate, String expectedFingerprint) {
            super(crypto);
            this.crypto = crypto;
            this.keyPair = keyPair;
            this.certificate = certificate;
            this.expectedFingerprint = expectedFingerprint;
        }

        @Override
        public void init(TlsClientContext context) {
            super.init(context);
            this.context = context;
        }

        @Override
        public ProtocolVersion[] getProtocolVersions() {
            return new ProtocolVersion[]{ProtocolVersion.DTLSv12};
        }

        @Override
        public int[] getCipherSuites() {
            return new int[]{
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
                CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
                CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256
            };
        }

        @Override
        public TlsAuthentication getAuthentication() {
            return new TlsAuthentication() {
                @Override
                public void notifyServerCertificate(TlsServerCertificate server)
                        throws IOException {
                    try {
                        byte[] encoded = server.getCertificate()
                            .getCertificateAt(0).getEncoded();
                        if (!fingerprintMatches(encoded, expectedFingerprint)) {
                            throw new IOException("relay fingerprint mismatch");
                        }
                    } catch (IOException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IOException(e);
                    }
                }

                @Override
                public TlsCredentials getClientCredentials(
                        CertificateRequest request) {
                    return new JcaDefaultTlsCredentialedSigner(
                        new org.bouncycastle.tls.crypto.TlsCryptoParameters(context),
                        crypto,
                        keyPair.getPrivate(), certificate,
                        new SignatureAndHashAlgorithm(
                            org.bouncycastle.tls.HashAlgorithm.sha256,
                            org.bouncycastle.tls.SignatureAlgorithm.ecdsa));
                }
            };
        }
    }
}
