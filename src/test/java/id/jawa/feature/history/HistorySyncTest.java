package id.jawa.feature.history;

import com.google.protobuf.ByteString;
import id.jawa.domain.store.InMemoryIdentityStore;
import id.jawa.domain.store.InMemoryMessageSecretStore;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Sha256;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HistorySyncTest {

    private static final String PN = "6281234567890@s.whatsapp.net";
    private static final String LID = "123456789012345@lid";
    private static final String OWN_PN = "6289999999999@s.whatsapp.net";
    private static final String OWN_LID = "987654321098765@lid";

    private static byte[] deflate(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            deflater.write(raw);
        }
        return out.toByteArray();
    }

    private static Wa.HistorySync sampleSync(byte[] tcToken, byte[] secret) {
        Wa.Message poll = Wa.Message.newBuilder()
            .setPollCreationMessage(Wa.Message.PollCreationMessage.newBuilder()
                .setName("Makan apa?")
                .addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                    .setOptionName("Nasi"))
                .addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                    .setOptionName("Mie"))
                .setSelectableOptionsCount(1))
            .build();
        Wa.WebMessageInfo pollInfo = Wa.WebMessageInfo.newBuilder()
            .setKey(Wa.MessageKey.newBuilder()
                .setRemoteJid(LID).setFromMe(false).setId("POLL1")
                .setParticipant(LID))
            .setMessage(poll)
            .setMessageTimestamp(1_700_000_000L)
            .setMessageSecret(ByteString.copyFrom(secret))
            .build();
        Wa.WebMessageInfo ownInfo = Wa.WebMessageInfo.newBuilder()
            .setKey(Wa.MessageKey.newBuilder()
                .setRemoteJid(LID).setFromMe(true).setId("OWN1"))
            .setMessage(Wa.Message.newBuilder().setConversation("halo"))
            .setMessageTimestamp(1_700_000_100L)
            .setMessageSecret(ByteString.copyFrom(secret))
            .build();
        Wa.Conversation conversation = Wa.Conversation.newBuilder()
            .setId(LID)
            .setPnJid(PN)
            .setLidJid(LID)
            .setTcToken(ByteString.copyFrom(tcToken))
            .setTcTokenTimestamp(1_700_000_000L)
            .setTcTokenSenderTimestamp(1_699_900_000L)
            .addMessages(Wa.HistorySyncMsg.newBuilder().setMessage(pollInfo))
            .addMessages(Wa.HistorySyncMsg.newBuilder().setMessage(ownInfo))
            .build();
        return Wa.HistorySync.newBuilder()
            .setSyncType(Wa.HistorySync.HistorySyncType.RECENT)
            .addConversations(conversation)
            .addPushnames(Wa.Pushname.newBuilder()
                .setId(PN).setPushname("Nathan"))
            .addPhoneNumberToLidMappings(Wa.PhoneNumberToLIDMapping.newBuilder()
                .setPnJid(PN).setLidJid(LID))
            .build();
    }

    @Test
    void inlineChunkDecodesAndExtractsState() throws Exception {
        byte[] tcToken = new byte[16];
        byte[] secret = new byte[32];
        for (int i = 0; i < secret.length; i++) secret[i] = (byte) (i + 1);
        Wa.HistorySync sync = sampleSync(tcToken, secret);
        byte[] deflated = deflate(sync.toByteArray());
        var notification = Wa.Message.HistorySyncNotification.newBuilder()
            .setSyncType(Wa.Message.HistorySyncType.RECENT)
            .setChunkOrder(1)
            .setFileSha256(ByteString.copyFrom(Sha256.hash(deflated)))
            .setInitialHistBootstrapInlinePayload(
                ByteString.copyFrom(deflated))
            .build();

        HistorySyncManager.verifyPayloadHash(notification, deflated);
        Wa.HistorySync decoded = HistorySyncManager.decodeInline(notification);
        assertThat(decoded.getConversationsCount()).isEqualTo(1);

        IdentityManager identity =
            new IdentityManager(new InMemoryIdentityStore());
        MessageSecretManager secrets = new MessageSecretManager(
            new InMemoryMessageSecretStore(), identity);
        HistorySyncManager.Chunk chunk = HistorySyncManager.process(
            notification, decoded, identity, secrets,
            List.of(OWN_PN, OWN_LID));

        assertThat(chunk.messages()).hasSize(2);
        assertThat(chunk.pushnames()).hasSize(1);
        assertThat(chunk.extraction().lidMappings()).isGreaterThanOrEqualTo(1);
        assertThat(chunk.extraction().privacyTokens()).isEqualTo(1);
        assertThat(chunk.extraction().messageSecrets()).isEqualTo(2);

        assertThat(identity.pnForLid(LID)).contains(PN);
        var token = identity.validPrivacyToken(PN, 1_700_000_100L);
        assertThat(token).isPresent();
        assertThat(token.get().jid()).isEqualTo(LID);
        assertThat(token.get().senderTimestamp()).isEqualTo(1_699_900_000L);

        var pollSecret = secrets.find(LID, PN, "POLL1");
        assertThat(pollSecret).isPresent();
        assertThat(pollSecret.get().pollName()).isEqualTo("Makan apa?");
        assertThat(pollSecret.get().pollOptions())
            .containsExactly("Nasi", "Mie");
        assertThat(secrets.find(LID, OWN_LID, "OWN1")).isPresent();
        assertThat(secrets.find(LID, OWN_PN, "OWN1")).isPresent();
    }

    @Test
    void externalBlobDecryptsWithHistoryKeys() throws Exception {
        byte[] mediaKey = new byte[32];
        for (int i = 0; i < mediaKey.length; i++) mediaKey[i] = (byte) (i + 7);
        Wa.HistorySync sync = sampleSync(new byte[16], new byte[32]);
        byte[] deflated = deflate(sync.toByteArray());
        MediaCrypto.EncryptedMedia encrypted = MediaCrypto.encrypt(
            deflated, mediaKey, MediaCrypto.MediaType.HISTORY);

        byte[] decrypted = MediaCrypto.decrypt(encrypted.uploadBytes(),
            mediaKey, MediaCrypto.MediaType.HISTORY);
        assertThat(decrypted).isEqualTo(deflated);
        assertThat(HistorySyncManager.decodePayload(decrypted)
            .getConversationsCount()).isEqualTo(1);

        var notification = Wa.Message.HistorySyncNotification.newBuilder()
            .setFileSha256(ByteString.copyFrom(new byte[32]))
            .build();
        assertThatThrownBy(() -> HistorySyncManager.verifyPayloadHash(
                notification, deflated))
            .isInstanceOf(IOException.class);
    }

    @Test
    void notificationExtractionAndRequestBuilders() {
        var notification = Wa.Message.HistorySyncNotification.newBuilder()
            .setSyncType(Wa.Message.HistorySyncType.ON_DEMAND)
            .setChunkOrder(3)
            .build();
        Wa.Message message = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type
                    .HISTORY_SYNC_NOTIFICATION)
                .setHistorySyncNotification(notification))
            .build();
        assertThat(HistorySyncManager.notificationOf(message))
            .contains(notification);
        assertThat(HistorySyncManager.notificationOf(
            Wa.Message.newBuilder().setConversation("x").build())).isEmpty();

        Wa.Message onDemand = HistorySyncManager.buildOnDemandRequest(
            PN, "MSG1", false, 50, 1_700_000_000_000L, OWN_LID);
        var peer = onDemand.getProtocolMessage()
            .getPeerDataOperationRequestMessage();
        assertThat(peer.getPeerDataOperationRequestType()).isEqualTo(
            Wa.Message.PeerDataOperationRequestType.HISTORY_SYNC_ON_DEMAND);
        assertThat(peer.getHistorySyncOnDemandRequest().getChatJid())
            .isEqualTo(PN);
        assertThat(peer.getHistorySyncOnDemandRequest().getOnDemandMsgCount())
            .isEqualTo(50);
        assertThat(peer.getHistorySyncOnDemandRequest().getAccountLid())
            .isEqualTo(OWN_LID);

        Wa.Message full = HistorySyncManager.buildFullHistoryRequest("req-1");
        var fullPeer = full.getProtocolMessage()
            .getPeerDataOperationRequestMessage();
        assertThat(fullPeer.getPeerDataOperationRequestType()).isEqualTo(
            Wa.Message.PeerDataOperationRequestType
                .FULL_HISTORY_SYNC_ON_DEMAND);
        assertThat(fullPeer.getFullHistorySyncOnDemandRequest()
            .getRequestMetadata().getRequestId()).isEqualTo("req-1");
        assertThat(fullPeer.getFullHistorySyncOnDemandRequest()
            .getHistorySyncConfig().getOnDemandReady()).isTrue();

        Wa.Message retry = HistorySyncManager.buildChunkRetryRequest(
            notification, "notif-1");
        var retryPeer = retry.getProtocolMessage()
            .getPeerDataOperationRequestMessage();
        assertThat(retryPeer.getHistorySyncChunkRetryRequest().getChunkOrder())
            .isEqualTo(3);
        assertThat(retryPeer.getHistorySyncChunkRetryRequest()
            .getRegenerateChunk()).isTrue();
    }

    @Test
    void peerRequestResponsesParse() {
        Wa.Message response = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type
                    .PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE)
                .setPeerDataOperationRequestResponseMessage(Wa.Message
                    .PeerDataOperationRequestResponseMessage.newBuilder()
                    .addPeerDataOperationResult(Wa.Message
                        .PeerDataOperationRequestResponseMessage
                        .PeerDataOperationResult.newBuilder()
                        .setFullHistorySyncOnDemandRequestResponse(Wa.Message
                            .PeerDataOperationRequestResponseMessage
                            .PeerDataOperationResult
                            .FullHistorySyncOnDemandRequestResponse.newBuilder()
                            .setRequestMetadata(Wa.Message
                                .FullHistorySyncOnDemandRequestMetadata
                                .newBuilder().setRequestId("req-1"))
                            .setResponseCode(Wa.Message
                                .PeerDataOperationRequestResponseMessage
                                .PeerDataOperationResult
                                .FullHistorySyncOnDemandResponseCode
                                .REQUEST_SUCCESS)))
                    .addPeerDataOperationResult(Wa.Message
                        .PeerDataOperationRequestResponseMessage
                        .PeerDataOperationResult.newBuilder()
                        .setHistorySyncChunkRetryResponse(Wa.Message
                            .PeerDataOperationRequestResponseMessage
                            .PeerDataOperationResult
                            .HistorySyncChunkRetryResponse.newBuilder()
                            .setRequestId("retry-1")
                            .setCanRecover(true)))))
            .build();
        var parsed = HistorySyncManager.parseRequestResponses(response);
        assertThat(parsed).hasSize(2);
        assertThat(parsed.get(0).kind()).isEqualTo("full-history");
        assertThat(parsed.get(0).requestId()).isEqualTo("req-1");
        assertThat(parsed.get(0).responseCode()).isZero();
        assertThat(parsed.get(1).kind()).isEqualTo("chunk-retry");
        assertThat(parsed.get(1).canRecover()).isTrue();
    }
}
