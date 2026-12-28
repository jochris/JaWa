package id.jawa.client;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.WaConstants;
import id.jawa.domain.store.FilePreKeyStorage;
import id.jawa.domain.store.FileSenderKeyStorage;
import id.jawa.domain.store.FileSessionStorage;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.domain.store.InMemorySignalKeyStore;
import id.jawa.domain.store.PersistentStore;
import id.jawa.feature.appstate.AppStateManager;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.appstate.AppStateStateStore;
import id.jawa.feature.appstate.FileAppStateKeyStorage;
import id.jawa.feature.pairing.ClientPayloadBuilder;
import id.jawa.feature.pairing.PairingCodeHandler;
import id.jawa.feature.pairing.PairingHandler;
import id.jawa.feature.pairing.PasskeyPairing;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.KyberPreKeyStore;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryDecoder;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.connection.FrameSocket;
import id.jawa.protocol.connection.NoiseHandshake;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import id.jawa.protocol.crypto.Sha256;
import org.whispersystems.libsignal.InvalidKeyException;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.ecc.ECKeyPair;
import org.whispersystems.libsignal.state.PreKeyRecord;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class ConnectionOps {

    private final JaWaClient c;

    ConnectionOps(JaWaClient c) {
        this.c = c;
    }

    /**
     * Fetches the latest WhatsApp Web client revision dynamically from the live service worker.
     *
     * @return Version triplet [primary, secondary, tertiary]
     */
    public static int[] fetchLatestVersion() {
        return WaConstants.fetchLatestVersion();
    }

    /**
     * Confirms the Shortcake verification code and sends the encrypted
     * pairing request that finishes linking.
     */
    public CompletableFuture<BinaryNode> sendPasskeyConfirmation() {
        BinaryNode iq = c.passkeyPairing.buildConfirmationIq(newIqId(), c.creds);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(
                    "encrypted pairing request rejected: " + resp);
            }
            c.passkeyPairing.clear();
            return resp;
        });
    }

    /**
     * Establishes a WebSocket connection to WhatsApp servers and initiates the Noise cryptographic handshake.
     *
     * @throws Exception if network connection or cryptographic handshake fails
     */
    public synchronized void connect() throws Exception {
        connectInternal(true);
    }

    synchronized void connectInternal(boolean manual) throws Exception {
        if (c.frame != null && c.frame.isOpen()) {
            throw new IllegalStateException("already connected");
        }
        if (manual) {
            c.lifecycleGeneration.incrementAndGet();
            c.closing.set(false);
            c.terminated.set(false);
            if (c.closeLatch.getCount() == 0) {
                c.closeLatch = new java.util.concurrent.CountDownLatch(1);
            }
        }
        try {
            connectLocked();
        } catch (Exception | Error e) {
            if (c.keepalive != null) { c.keepalive.shutdownNow(); c.keepalive = null; }
            if (c.frame != null) { try { c.frame.close(); } catch (Throwable ignored) {} c.frame = null; }
            c.noise = null;
            c.transport = null;
            failPendingIqs("connect failed");
            throw e;
        }
    }

    private void connectLocked() throws Exception {
        if (c.frame != null) { try { c.frame.close(); } catch (Throwable ignored) {} c.frame = null; }

        if (c.syncVersion && WaConstants.WS_URL.equals(c.wsUrl)) {
            try {
                WaConstants.fetchLatestVersion(Duration.ofSeconds(3));
            } catch (Exception t) {
                JaWaClient.LOG.debug("Could not fetch latest WA version dynamically, using fallback", t);
            }
        }

        c.creds = c.store.load();
        if (c.creds != null && c.creds.meLid != null && c.creds.meJid != null) {
            c.identityOps.learnLidMapping(c.creds.meLid, c.creds.meJid, LidMapping.Source.SELF);
        }
        c.identityManager.pruneExpiredPrivacyTokens();
        boolean isPairing = (c.creds == null || c.creds.account == null);
        if (c.creds == null) {
            c.creds = AuthCreds.generate();
            JaWaClient.LOG.info("No creds found: generated fresh pair: regId={}", c.creds.registrationId);
        } else if (isPairing) {
            JaWaClient.LOG.info("Found unpaired creds (regId={}): resuming QR pairing", c.creds.registrationId);
        } else {
            JaWaClient.LOG.info("Found paired creds: login mode (jid={})", c.creds.meJid);
        }

        c.frame = new FrameSocket(null, c.wsUrl, c.proxy);
        c.frame.connect();

        KeyPair25519 ephemeral = Curve25519.generateKeyPair();
        c.noise = new NoiseHandshake(ephemeral, WaConstants.WA_HEADER);

        Wa.HandshakeMessage clientHello = Wa.HandshakeMessage.newBuilder()
                .setClientHello(Wa.HandshakeMessage.ClientHello.newBuilder()
                        .setEphemeral(ByteString.copyFrom(ephemeral.publicKey()))
                        .build())
                .build();
        c.frame.send(clientHello.toByteArray());

        byte[] serverHelloBytes = c.frame.receive(15_000);
        if (serverHelloBytes == null) throw new IllegalStateException("ServerHello timeout");
        Wa.HandshakeMessage serverFrame = Wa.HandshakeMessage.parseFrom(serverHelloBytes);
        Wa.HandshakeMessage.ServerHello serverHello = serverFrame.getServerHello();

        byte[] encStatic = c.noise.processServerHello(
            serverHello.getEphemeral().toByteArray(),
            serverHello.getStatic().toByteArray(),
            serverHello.getPayload().toByteArray(),
            c.creds.noiseKey
        );

        Wa.ClientPayload payload = isPairing
                ? ClientPayloadBuilder.register(c.creds)
                : ClientPayloadBuilder.login(c.creds);
        byte[] encPayload = c.noise.encrypt(payload.toByteArray());

        Wa.HandshakeMessage clientFinish = Wa.HandshakeMessage.newBuilder()
                .setClientFinish(Wa.HandshakeMessage.ClientFinish.newBuilder()
                        .setStatic(ByteString.copyFrom(encStatic))
                        .setPayload(ByteString.copyFrom(encPayload))
                        .build())
                .build();
        c.frame.send(clientFinish.toByteArray());

        c.transport = c.noise.finish();
        if (c.store instanceof PersistentStore persistentStore && c.sessionStorage == null) {
            c.sessionStorage     = new FileSessionStorage(persistentStore);
            c.preKeyStorage      = new FilePreKeyStorage(persistentStore);
            c.senderKeyStorage   = new FileSenderKeyStorage(persistentStore);
            c.appStateKeyStorage = new FileAppStateKeyStorage(persistentStore);
            c.signalStore        = new InMemorySignalKeyStore(c.preKeyStorage);
            c.senderKeyStore     = new InMemorySenderKeyStore(c.senderKeyStorage);
            c.appStateProcessor  = new AppStateProcessor(c.appStateKeyStorage);
            c.appStateManager    = new AppStateManager(c.appStateKeyStorage, c.appStateProcessor,
                new AppStateStateStore(persistentStore), this::sendIqAsync, this::newIqId,
                c.mediaOps::downloadExternalAppStateBlob);
            c.kyberPreKeyStore   = new KyberPreKeyStore(persistentStore);
        } else if (c.signalDir != null && c.sessionStorage == null) {
            c.sessionStorage     = new FileSessionStorage(c.signalDir.resolve("sessions"));
            c.preKeyStorage      = new FilePreKeyStorage(c.signalDir.resolve("prekeys"));
            c.senderKeyStorage   = new FileSenderKeyStorage(c.signalDir.resolve("sender-keys"));
            c.appStateKeyStorage = new FileAppStateKeyStorage(c.signalDir.resolve("appstate-keys"));
            c.signalStore        = new InMemorySignalKeyStore(c.preKeyStorage);
            c.senderKeyStore     = new InMemorySenderKeyStore(c.senderKeyStorage);
            c.appStateProcessor  = new AppStateProcessor(c.appStateKeyStorage);
            c.appStateManager    = new AppStateManager(c.appStateKeyStorage, c.appStateProcessor,
                new AppStateStateStore(c.signalDir.resolve("appstate-state")),
                this::sendIqAsync, this::newIqId, c.mediaOps::downloadExternalAppStateBlob);
            c.kyberPreKeyStore   = new KyberPreKeyStore(c.signalDir);
        }
        if (c.kyberPreKeyStore == null) {
            c.kyberPreKeyStore = new KyberPreKeyStore((java.nio.file.Path) null);
        }
        if (c.protocolStore == null || c.sessionStorage != null) {
            c.protocolStore = new JaWaProtocolStore(c.creds, c.sessionStorage);
        }

        if (c.preKeyStorage != null) {

            c.preKeyStorage.pruneKeepHighest(600);
            for (var entry : c.preKeyStorage.snapshot().entrySet()) {
                try {
                    byte[] prefixedPub = Curve25519.prependType(entry.getValue().publicKey());
                    ECKeyPair kp =
                        new ECKeyPair(
                            Curve.decodePoint(prefixedPub, 0),
                            Curve.decodePrivatePoint(entry.getValue().privateKey()));
                    c.protocolStore.storePreKey(entry.getKey(),
                        new PreKeyRecord(entry.getKey(), kp));
                } catch (InvalidKeyException e) {
                    JaWaClient.LOG.warn("Failed to re-mirror persisted pre-key {} into protocolStore", entry.getKey(), e);
                }
            }
            JaWaClient.LOG.info("Re-mirrored {} persisted pre-key(s) into protocolStore", c.preKeyStorage.size());
        }
        JaWaClient.LOG.info("Noise handshake complete: steady state {}", isPairing ? "(pairing)" : "(login)");

        c.readerThread = Thread.ofVirtual().name("jawa-reader").start(this::readLoop);
        c.profileOps.startKeepalive();
    }

    public void join() throws InterruptedException {
        c.closeLatch.await();
    }

    void readLoop() {
        PairingHandler pair = new PairingHandler(c.creds);
        try {
            while (!c.closing.get() && c.frame.isOpen()) {
                byte[] enc = c.frame.receive(60_000);
                if (enc == null) {
                    if (!c.frame.isOpen()) break;
                    continue;
                }
                byte[] plain = c.transport.decrypt(enc);
                BinaryNode node = BinaryDecoder.decode(plain);
                JaWaClient.LOG.trace("recv: {}", node);

                try {
                    if (c.receiveOps.handleStanza(node, pair)) continue;
                    c.listener.onStanza(node);
                } catch (Throwable per) {
                    JaWaClient.LOG.warn("Error handling stanza {}: continuing", node.tag(), per);
                }
            }
        } catch (Throwable t) {
            if (!c.closing.get() && !c.reconnectAfterPair.get() && !c.terminated.get()) {
                c.listener.onError(t);
            }
        } finally {
            if (c.reconnectAfterPair.compareAndSet(true, false)) {
                Thread.ofVirtual().name("jawa-reconnect").start(this::doReconnectPostPair);
            } else if (!c.closing.get() && !c.terminated.get() && c.autoReconnect && c.creds != null && c.creds.account != null) {
                Thread.ofVirtual().name("jawa-autoreconnect").start(this::doAutoReconnect);
            } else {
                close();
            }
        }
    }

    void doAutoReconnect() {
        long generation = c.lifecycleGeneration.get();
        int attempt = c.reconnectAttempts.incrementAndGet();
        long sleepMs = JaWaClient.RECONNECT_BACKOFF_MS[Math.min(attempt - 1, JaWaClient.RECONNECT_BACKOFF_MS.length - 1)];
        JaWaClient.LOG.info("Auto-reconnect attempt {} in {}ms", attempt, sleepMs);
        synchronized (c) {
            if (c.frame != null) { try { c.frame.close(); } catch (Throwable ignored) {} c.frame = null; }
            if (c.keepalive != null) { c.keepalive.shutdownNow(); c.keepalive = null; }
            c.noise = null;
            c.transport = null;
            failPendingIqs("connection lost");
        }
        try { Thread.sleep(sleepMs); }
        catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        if (c.closing.get() || c.terminated.get()
                || generation != c.lifecycleGeneration.get()
                || (c.frame != null && c.frame.isOpen())) return;
        try {
            connectInternal(false);
            JaWaClient.LOG.info("Auto-reconnect succeeded on attempt {}", attempt);
        } catch (Exception e) {
            JaWaClient.LOG.warn("Auto-reconnect attempt {} failed: {}", attempt, e.toString());
            if (!c.closing.get() && !c.terminated.get() && c.autoReconnect) {
                Thread.ofVirtual().name("jawa-autoreconnect").start(this::doAutoReconnect);
            } else {
                c.listener.onError(e);
                close();
            }
        }
    }

    void doReconnectPostPair() {
        if (c.frame != null) { try { c.frame.close(); } catch (Throwable ignored) {} c.frame = null; }
        if (c.keepalive != null) { c.keepalive.shutdownNow(); c.keepalive = null; }
        c.noise = null;
        c.transport = null;
        failPendingIqs("connection lost");

        try { Thread.sleep(500); }
        catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        if (c.closing.get()) return;
        try {
            connectInternal(false);
            JaWaClient.LOG.info("Auto-reconnected post-pair → login mode");
        } catch (Exception e) {
            JaWaClient.LOG.error("Auto-reconnect failed", e);
            c.listener.onError(e);
            close();
        }
    }

    String newIqId() {
        return Bytes.toHex(Bytes.random(8));
    }

    public String generateMessageId() {
        ByteBuffer bb = ByteBuffer.allocate(8 + 64 + 16);
        bb.putLong(System.currentTimeMillis() / 1000L);
        if (c.creds != null && c.creds.meJid != null) {
            Jid j = Jid.parse(c.creds.meJid);
            if (j != null && j.user() != null) {
                bb.put((j.user() + "@c.us").getBytes(StandardCharsets.UTF_8));
            }
        }
        bb.put(Bytes.random(16));
        bb.flip();
        byte[] input = new byte[bb.remaining()];
        bb.get(input);
        byte[] hash = Sha256.hash(input);
        byte[] prefix = Arrays.copyOfRange(hash, 0, 9);
        return "3EB0" + Bytes.toHex(prefix).toUpperCase();
    }

    void failPendingIqs(String reason) {
        var pending = new ArrayList<>(c.pendingIqResults.values());
        c.pendingIqResults.clear();
        for (var future : pending) {
            future.completeExceptionally(new IllegalStateException(reason));
        }
    }

    public String sendIq(BinaryNode iq, Consumer<BinaryNode> onResponse) {
        sendIqAsync(iq).whenComplete((resp, err) -> {
            if (err != null) {
                JaWaClient.LOG.warn("IQ {} failed: {}", iq.attr("id"), err.toString());
            } else if (onResponse != null) {
                onResponse.accept(resp);
            }
        });
        return iq.attr("id");
    }

    public CompletableFuture<BinaryNode> sendIqAsync(BinaryNode iq) {
        String id = iq.attr("id");
        if (id == null) throw new IllegalArgumentException("iq has no id attribute");
        var future = new CompletableFuture<BinaryNode>();
        if (c.pendingIqResults.putIfAbsent(id, future) != null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("duplicate IQ id: " + id));
        }
        boolean sent;
        try {
            sent = c.messageOps.send(iq);
        } catch (RuntimeException e) {
            c.pendingIqResults.remove(id, future);
            return CompletableFuture.failedFuture(e);
        }
        if (!sent) {
            c.pendingIqResults.remove(id, future);
            return CompletableFuture.failedFuture(
                new IllegalStateException("not connected"));
        }
        return future.orTimeout(60, TimeUnit.SECONDS)
            .whenComplete((resp, err) -> c.pendingIqResults.remove(id, future));
    }

    public CompletableFuture<String> requestPairingCode(String phoneNumber, String customCode) {
        if (c.creds.account != null) {
            throw new IllegalStateException("already paired (creds.account is set): cannot request a pairing code");
        }
        c.pairCodeHandler = new PairingCodeHandler(c.creds);
        String iqId = newIqId();
        BinaryNode iq = c.pairCodeHandler.buildCompanionHello(iqId, phoneNumber, customCode);
        try { c.store.save(c.creds); } catch (Exception e) { JaWaClient.LOG.warn("save creds failed", e); }
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("companion_hello rejected: " + resp);
            }
            return c.pairCodeHandler.pairingCode();
        });
    }

    void sendActivePassive() {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of(
                "to",    Jid.SERVER_WHATSAPP,
                "xmlns", "passive",
                "type",  "set",
                "id",    iqId
            ),
            List.of(new BinaryNode("active", Map.of(), null)));
        sendIq(iq, resp -> {
            if ("error".equals(resp.attr("type"))) {
                JaWaClient.LOG.warn("active/passive IQ rejected: {}", resp);
            } else {
                JaWaClient.LOG.debug("Server acknowledged active mode (id={})", iqId);
            }
        });
    }

    public void close() {
        c.lifecycleGeneration.incrementAndGet();
        if (!c.closing.compareAndSet(false, true)) {
            c.closeLatch.countDown();
            return;
        }
        c.connectedAtEpochSec = 0;
        if (c.keepalive != null) { c.keepalive.shutdownNow(); c.keepalive = null; }
        if (c.retryScheduler != null) { c.retryScheduler.shutdownNow(); c.retryScheduler = null; }
        failPendingIqs("client closed");
        if (c.frame != null) c.frame.close();
        c.closeLatch.countDown();
    }

    public void disconnect() {
        close();
    }

    public CompletableFuture<Void> logout() {
        if (c.creds == null || c.creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        String iqId = newIqId();
        BinaryNode rmDevice = new BinaryNode("remove-companion-device", Map.of(
            "jid", c.creds.meJid,
            "reason", "user_initiated"
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "md",
            "id", iqId
        ), List.of(rmDevice));
        return sendIqAsync(iq).handle((resp, err) -> {
            try {
                c.store.clear();
            } catch (Exception ignored) {}
            c.protocolStore = null;
            close();
            return null;
        });
    }

    public CompletableFuture<String> sendMexQuery(String queryId, String jsonVariables) {
        String iqId = newIqId();
        String payload = "{\"variables\":" + (jsonVariables != null && !jsonVariables.isBlank() ? jsonVariables : "{}") + "}";
        BinaryNode queryNode = new BinaryNode("query",
            Map.of("query_id", queryId),
            payload.getBytes(StandardCharsets.UTF_8));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "w:mex", "id", iqId),
            List.of(queryNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode res = resp.child("result");
            return res != null ? res.textContent() : null;
        });
    }

    /**
     * Sends a WebAuthn assertion obtained from the owner's authenticator,
     * completing the passkey prologue. Call after
     * {@link Listener#onPasskeyRequest} when no signer is configured.
     */
    public CompletableFuture<BinaryNode> sendPasskeyResponse(
            PasskeyPairing.Assertion assertion) {
        return sendIqAsync(PasskeyPairing.buildGetRefIq(newIqId()))
            .thenCompose(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("get ref rejected: " + resp);
                }
                String ref = PasskeyPairing.parseRef(resp);
                return sendIqAsync(c.passkeyPairing.buildPrologueIq(
                    newIqId(), assertion, ref));
            })
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("passkey prologue rejected: " + resp);
                }
                return resp;
            });
    }
}
