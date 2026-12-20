package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.PreKeyBundleFetcher;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import org.junit.jupiter.api.Test;
import org.whispersystems.libsignal.IdentityKey;
import org.whispersystems.libsignal.SessionCipher;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.ecc.ECKeyPair;
import org.whispersystems.libsignal.protocol.PreKeySignalMessage;
import org.whispersystems.libsignal.state.PreKeyBundle;
import org.whispersystems.libsignal.state.PreKeyRecord;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RetryTest {
    private static final String OWN = "628999@s.whatsapp.net";
    private static final String OWN_LID = "999888@lid";
    private static final String PEER = "628111@s.whatsapp.net";
    private static final String PEER_DEVICE = "628111:2@s.whatsapp.net";
    private static final String GROUP = "120363@g.us";

    @Test
    void sentCacheEvictsAndFallsBackToUniqueId() {
        SentMessageCache cache = new SentMessageCache(2);
        cache.put(PEER, "A", MessageEncoder.text("a"), 1);
        cache.put(GROUP, "B", MessageEncoder.text("b"), 2);
        cache.put(PEER, "C", MessageEncoder.text("c"), 3);
        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get(PEER, "A")).isEmpty();
        // Chat identity form differs (LID vs PN): unique id still resolves.
        assertThat(cache.get("123456@lid", "C")).isPresent();
        assertThat(cache.get(PEER, "C").get().message().getConversation())
            .isEqualTo("c");
    }

    @Test
    void parsesDmGroupAndOwnRetryReceipts() {
        BinaryNode dm = new BinaryNode("receipt",
            Map.of("id", "M1", "from", PEER_DEVICE, "type", "retry"),
            List.of(new BinaryNode("retry",
                Map.of("count", "2", "id", "M1", "t", "100", "v", "1"), null),
                new BinaryNode("registration", Map.of(), new byte[4]),
                new BinaryNode("keys", Map.of(), List.of())));
        var dmRequests = RetryManager.parseRetryReceipt(dm, List.of(OWN, OWN_LID));
        assertThat(dmRequests).hasSize(1);
        assertThat(dmRequests.get(0).chatJid()).isEqualTo(PEER);
        assertThat(dmRequests.get(0).requesterJid()).isEqualTo(PEER_DEVICE);
        assertThat(dmRequests.get(0).count()).isEqualTo(2);
        assertThat(dmRequests.get(0).hasKeys()).isTrue();
        assertThat(dmRequests.get(0).group()).isFalse();
        assertThat(dmRequests.get(0).fromMe()).isFalse();

        BinaryNode group = new BinaryNode("receipt",
            Map.of("id", "M2", "from", GROUP, "participant", PEER_DEVICE,
                "type", "retry"),
            List.of(new BinaryNode("retry",
                Map.of("count", "1", "id", "M2", "t", "101", "v", "1"), null),
                new BinaryNode("list", Map.of(), List.of(
                    new BinaryNode("item", Map.of("id", "M3"), null)))));
        var groupRequests = RetryManager.parseRetryReceipt(group, List.of(OWN));
        assertThat(groupRequests).hasSize(2);
        assertThat(groupRequests.get(0).chatJid()).isEqualTo(GROUP);
        assertThat(groupRequests.get(0).requesterJid()).isEqualTo(PEER_DEVICE);
        assertThat(groupRequests.get(0).group()).isTrue();
        assertThat(groupRequests.get(1).msgId()).isEqualTo("M3");

        BinaryNode own = new BinaryNode("receipt",
            Map.of("id", "M4", "from", "628999:3@s.whatsapp.net",
                "recipient", PEER, "type", "retry"),
            List.of(new BinaryNode("retry",
                Map.of("count", "1", "id", "M4", "t", "102", "v", "1"), null)));
        var ownRequests = RetryManager.parseRetryReceipt(own, List.of(OWN, OWN_LID));
        assertThat(ownRequests.get(0).chatJid()).isEqualTo(PEER);
        assertThat(ownRequests.get(0).fromMe()).isTrue();
    }

    @Test
    void classifiesUnavailablePlaceholders() {
        assertThat(RetryManager.classifyUnavailable(messageWith(
            new BinaryNode("unavailable", Map.of(), null))))
            .contains(RetryManager.UnavailableKind.OTHER);
        assertThat(RetryManager.classifyUnavailable(messageWith(
            new BinaryNode("unavailable", Map.of("type", "sender_drop"), null))))
            .contains(RetryManager.UnavailableKind.SENDER_DROP);
        assertThat(RetryManager.classifyUnavailable(messageWith(
            new BinaryNode("unavailable", Map.of("type", "view_once"), null))))
            .contains(RetryManager.UnavailableKind.VIEW_ONCE);
        assertThat(RetryManager.classifyUnavailable(new BinaryNode("message",
            Map.of("id", "X", "from", PEER, "hosted", "true"),
            List.of(new BinaryNode("unavailable", Map.of(), null)))))
            .contains(RetryManager.UnavailableKind.HOSTED);
        assertThat(RetryManager.classifyUnavailable(new BinaryNode("message",
            Map.of("id", "X", "from", PEER),
            List.of(new BinaryNode("unavailable", Map.of(), null),
                new BinaryNode("bot", Map.of(), null)))))
            .contains(RetryManager.UnavailableKind.BOT);
        // A stanza with ciphertext is not a placeholder.
        assertThat(RetryManager.classifyUnavailable(new BinaryNode("message",
            Map.of("id", "X", "from", PEER),
            List.of(new BinaryNode("unavailable", Map.of(), null),
                new BinaryNode("enc", Map.of("type", "msg"), new byte[]{1})))))
            .isEmpty();
        assertThat(RetryManager.UnavailableKind.OTHER.recoverable()).isTrue();
        assertThat(RetryManager.UnavailableKind.SENDER_DROP.recoverable()).isFalse();
    }

    private BinaryNode messageWith(BinaryNode child) {
        return new BinaryNode("message", Map.of("id", "X", "from", PEER),
            List.of(child));
    }

    @Test
    void placeholderRequestAndResponseRoundTrip() {
        Wa.Message request = RetryManager.buildPlaceholderResendRequest(
            GROUP, PEER, "M9", false);
        var protocol = request.getProtocolMessage();
        assertThat(protocol.getType()).isEqualTo(
            Wa.Message.ProtocolMessage.Type.PEER_DATA_OPERATION_REQUEST_MESSAGE);
        var pdo = protocol.getPeerDataOperationRequestMessage();
        assertThat(pdo.getPeerDataOperationRequestType()).isEqualTo(
            Wa.Message.PeerDataOperationRequestType.PLACEHOLDER_MESSAGE_RESEND);
        var key = pdo.getPlaceholderMessageResendRequest(0).getMessageKey();
        assertThat(key.getRemoteJid()).isEqualTo(GROUP);
        assertThat(key.getParticipant()).isEqualTo(PEER);
        assertThat(key.getId()).isEqualTo("M9");
        assertThat(key.getFromMe()).isFalse();

        Wa.WebMessageInfo info = Wa.WebMessageInfo.newBuilder()
            .setKey(key)
            .setMessage(MessageEncoder.text("pulih"))
            .setMessageTimestamp(1234)
            .build();
        Wa.Message response = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type
                    .PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE)
                .setPeerDataOperationRequestResponseMessage(
                    Wa.Message.PeerDataOperationRequestResponseMessage.newBuilder()
                        .setPeerDataOperationRequestType(
                            Wa.Message.PeerDataOperationRequestType
                                .PLACEHOLDER_MESSAGE_RESEND)
                        .setStanzaId("REQ1")
                        .addPeerDataOperationResult(
                            Wa.Message.PeerDataOperationRequestResponseMessage
                                .PeerDataOperationResult.newBuilder()
                                .setPlaceholderMessageResendResponse(
                                    Wa.Message.PeerDataOperationRequestResponseMessage
                                        .PeerDataOperationResult
                                        .PlaceholderMessageResendResponse.newBuilder()
                                        .setWebMessageInfoBytes(
                                            ByteString.copyFrom(info.toByteArray()))))))
            .build();
        var recovered = RetryManager.parsePlaceholderResponse(response, null);
        assertThat(recovered).hasSize(1);
        assertThat(recovered.get(0).text()).isEqualTo("pulih");
        assertThat(recovered.get(0).groupJid()).isEqualTo(GROUP);
        assertThat(recovered.get(0).senderJid()).isEqualTo(PEER);
        assertThat(recovered.get(0).msgId()).isEqualTo("M9");
        assertThat(recovered.get(0).unavailableRequestId()).isEqualTo("REQ1");
        assertThat(recovered.get(0).timestamp()).isEqualTo(1234);
    }

    @Test
    void pendingSenderKeyMessagesDrainByGroupSender() {
        var pending = new RetryManager.PendingSenderKeyMessages(2);
        pending.put(groupStanza("G1", PEER_DEVICE));
        pending.put(groupStanza("G2", "628222:1@s.whatsapp.net"));
        assertThat(pending.size()).isEqualTo(2);
        var drained = pending.drain(GROUP, PEER);
        assertThat(drained).hasSize(1);
        assertThat(drained.get(0).msgId()).isEqualTo("G1");
        assertThat(pending.size()).isEqualTo(1);
    }

    private BinaryNode groupStanza(String id, String participant) {
        return new BinaryNode("message",
            Map.of("id", id, "from", GROUP, "participant", participant),
            List.of(new BinaryNode("enc", Map.of("type", "skmsg"),
                new byte[]{1, 2, 3})));
    }

    @Test
    void groupRetryPlaintextEmbedsFreshSenderKeyDistribution() {
        AuthCreds creds = AuthCreds.generate();
        creds.meJid = "628999:4@s.whatsapp.net";
        Wa.Message withSkdm = GroupSender.withFreshSenderKeyDistribution(
            new InMemorySenderKeyStore(), creds, GROUP, false,
            MessageEncoder.text("halo grup"));
        assertThat(withSkdm.getConversation()).isEqualTo("halo grup");
        assertThat(withSkdm.hasSenderKeyDistributionMessage()).isTrue();
        assertThat(withSkdm.getSenderKeyDistributionMessage().getGroupId())
            .isEqualTo(GROUP);
        assertThat(withSkdm.getSenderKeyDistributionMessage()
            .getAxolotlSenderKeyDistributionMessage().size()).isPositive();
    }

    @Test
    void retryStanzaHasSingleEncAndDecryptsForRequester() throws Exception {
        AuthCreds senderCreds = AuthCreds.generate();
        senderCreds.meJid = "628999:4@s.whatsapp.net";
        AuthCreds peerCreds = AuthCreds.generate();
        peerCreds.meJid = PEER_DEVICE;
        JaWaProtocolStore senderStore = new JaWaProtocolStore(senderCreds);
        JaWaProtocolStore peerStore = new JaWaProtocolStore(peerCreds);
        installBundle(senderStore, peerCreds, PEER_DEVICE, peerStore);

        MessageSender.Result result = MessageSender.buildRetryStanza(
            senderStore, senderCreds, "M1", PEER_DEVICE, PEER_DEVICE,
            PEER_DEVICE, null, null, 2, 100,
            MessageEncoder.text("kirim ulang"));
        BinaryNode stanza = result.stanza();
        assertThat(stanza.attr("to")).isEqualTo(PEER_DEVICE);
        assertThat(stanza.attr("device_fanout")).isEqualTo("false");
        assertThat(stanza.attr("t")).isEqualTo("100");
        assertThat(stanza.children("participants")).isEmpty();
        assertThat(stanza.children("enc")).hasSize(1);
        BinaryNode enc = stanza.child("enc");
        assertThat(enc.attr("count")).isEqualTo("2");

        SignalProtocolAddress senderAddr =
            new SignalProtocolAddress("628999", 4);
        byte[] padded = new SessionCipher(peerStore, senderAddr)
            .decrypt(new PreKeySignalMessage(enc.bytesContent()));
        Wa.Message decrypted = Wa.Message.parseFrom(MessageEncoder.unpad(padded));
        assertThat(decrypted.getConversation()).isEqualTo("kirim ulang");
    }

    @Test
    void peerStanzaIsCategoryPeerWithMeta() throws Exception {
        AuthCreds creds = AuthCreds.generate();
        creds.meJid = "628999:4@s.whatsapp.net";
        creds.meLid = "999888:4@lid";
        AuthCreds primaryCreds = AuthCreds.generate();
        JaWaProtocolStore store = new JaWaProtocolStore(creds);
        JaWaProtocolStore primaryStore = new JaWaProtocolStore(primaryCreds);
        installBundle(store, primaryCreds, OWN_LID, primaryStore);

        Wa.Message request = RetryManager.buildPlaceholderResendRequest(
            PEER, PEER, "M7", false);
        MessageSender.Result result = MessageSender.buildPeerStanza(
            store, creds, "REQ7", OWN, OWN_LID, request);
        assertThat(result.stanza().attr("category")).isEqualTo("peer");
        assertThat(result.stanza().attr("to")).isEqualTo(OWN);
        assertThat(result.stanza().child("meta").attr("appdata"))
            .isEqualTo("default");
        assertThat(result.stanza().children("enc")).hasSize(1);
    }

    @Test
    void parsesRetryKeysBundle() {
        AuthCreds peerCreds = AuthCreds.generate();
        KeyPair25519 preKey = Curve25519.generateKeyPair();
        BinaryNode receipt = new BinaryNode("receipt",
            Map.of("id", "M1", "from", PEER_DEVICE, "type", "retry"),
            List.of(
                new BinaryNode("retry",
                    Map.of("count", "2", "id", "M1", "t", "100", "v", "1"), null),
                new BinaryNode("registration", Map.of(),
                    encodeUintBE(peerCreds.registrationId, 4)),
                new BinaryNode("keys", Map.of(), List.of(
                    new BinaryNode("type", Map.of(), new byte[]{5}),
                    new BinaryNode("identity", Map.of(),
                        peerCreds.signedIdentityKey.publicKey()),
                    new BinaryNode("key", Map.of(), List.of(
                        new BinaryNode("id", Map.of(), encodeUintBE(77, 3)),
                        new BinaryNode("value", Map.of(), preKey.publicKey()))),
                    new BinaryNode("skey", Map.of(), List.of(
                        new BinaryNode("id", Map.of(),
                            encodeUintBE(peerCreds.signedPreKey.keyId(), 3)),
                        new BinaryNode("value", Map.of(),
                            peerCreds.signedPreKey.keyPair().publicKey()),
                        new BinaryNode("signature", Map.of(),
                            peerCreds.signedPreKey.signature())))))));
        var bundle = PreKeyBundleFetcher.parseRetryBundle(receipt, PEER_DEVICE);
        assertThat(bundle).isNotNull();
        assertThat(bundle.address().user()).isEqualTo("628111");
        assertThat(bundle.address().device()).isEqualTo(2);
        assertThat(bundle.bundle().getRegistrationId())
            .isEqualTo(peerCreds.registrationId);
        assertThat(bundle.bundle().getPreKeyId()).isEqualTo(77);
        assertThat(bundle.bundle().getSignedPreKeyId())
            .isEqualTo(peerCreds.signedPreKey.keyId());
    }

    private void installBundle(JaWaProtocolStore store, AuthCreds peerCreds,
                               String peerJid, JaWaProtocolStore peerStore)
            throws Exception {
        KeyPair25519 preKey = Curve25519.generateKeyPair();
        int preKeyId = 42;
        ECKeyPair preKeyPair = new ECKeyPair(
            Curve.decodePoint(Curve25519.prependType(preKey.publicKey()), 0),
            Curve.decodePrivatePoint(preKey.privateKey()));
        peerStore.storePreKey(preKeyId, new PreKeyRecord(preKeyId, preKeyPair));
        Jid jid = Jid.parse(peerJid);
        PreKeyBundle bundle = new PreKeyBundle(
            peerCreds.registrationId,
            jid.device(),
            preKeyId,
            Curve.decodePoint(Curve25519.prependType(preKey.publicKey()), 0),
            peerCreds.signedPreKey.keyId(),
            Curve.decodePoint(Curve25519.prependType(
                peerCreds.signedPreKey.keyPair().publicKey()), 0),
            peerCreds.signedPreKey.signature(),
            new IdentityKey(Curve.decodePoint(Curve25519.prependType(
                peerCreds.signedIdentityKey.publicKey()), 0)));
        SessionBootstrap.installAll(store,
            List.of(new PreKeyBundleFetcher.FetchedBundle(jid, bundle)));
    }

    private static byte[] encodeUintBE(int value, int width) {
        byte[] out = new byte[width];
        for (int i = 0; i < width; i++) {
            out[width - 1 - i] = (byte) ((value >>> (8 * i)) & 0xFF);
        }
        return out;
    }
}
