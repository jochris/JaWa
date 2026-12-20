package id.jawa.feature.history;

import id.jawa.domain.model.LidMapping;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Sha256;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.InflaterInputStream;

/**
 * History-sync chunk decoding, peer request builders, and extraction of
 * the state history carries: LID mappings, trusted-contact tokens, and
 * per-message secrets.
 *
 * <p>Chunks arrive as {@code HISTORY_SYNC_NOTIFICATION} protocol messages
 * from the primary phone, either inline
 * ({@code initialHistBootstrapInlinePayload}, zlib-deflated) or as an
 * encrypted media blob ({@code directPath} + {@code mediaKey}, media type
 * {@code WhatsApp History Keys}) whose plaintext is the same deflated
 * {@code HistorySync} protobuf.</p>
 */
public final class HistorySyncManager {

    /** Upper bound for one inflated chunk, guarding against zip bombs. */
    public static final int MAX_INFLATED_BYTES = 256 * 1024 * 1024;

    private HistorySyncManager() {}

    /** One decoded history chunk plus what extraction pulled out of it. */
    public record Chunk(Wa.Message.HistorySyncNotification notification,
                        Wa.HistorySync sync,
                        List<Wa.Conversation> conversations,
                        List<Wa.WebMessageInfo> messages,
                        List<Wa.Pushname> pushnames,
                        Extraction extraction) {}

    /** Counts of state extracted from one chunk. */
    public record Extraction(int lidMappings, int privacyTokens,
                             int messageSecrets) {}

    /** Peer response to a full-history or chunk-retry request. */
    public record RequestResponse(String kind, String requestId,
                                  int responseCode, boolean canRecover) {}

    /** Notification carried by a protocol message, when present. */
    public static Optional<Wa.Message.HistorySyncNotification> notificationOf(
            Wa.Message message) {
        if (message == null || !message.hasProtocolMessage()) {
            return Optional.empty();
        }
        var protocol = message.getProtocolMessage();
        if (protocol.getType()
                != Wa.Message.ProtocolMessage.Type.HISTORY_SYNC_NOTIFICATION
                || !protocol.hasHistorySyncNotification()) {
            return Optional.empty();
        }
        return Optional.of(protocol.getHistorySyncNotification());
    }

    public static boolean hasInlinePayload(
            Wa.Message.HistorySyncNotification notification) {
        return notification != null
            && !notification.getInitialHistBootstrapInlinePayload().isEmpty();
    }

    /** Decodes the inline deflated payload of a notification. */
    public static Wa.HistorySync decodeInline(
            Wa.Message.HistorySyncNotification notification) throws IOException {
        if (!hasInlinePayload(notification)) {
            throw new IOException("history notification has no inline payload");
        }
        return decodePayload(
            notification.getInitialHistBootstrapInlinePayload().toByteArray());
    }

    /**
     * Inflates and parses one deflated history payload. A payload that is
     * already a raw {@code HistorySync} protobuf is accepted as-is.
     */
    public static Wa.HistorySync decodePayload(byte[] payload) throws IOException {
        if (payload == null || payload.length == 0) {
            throw new IOException("empty history payload");
        }
        try {
            return Wa.HistorySync.parseFrom(inflate(payload));
        } catch (IOException | RuntimeException inflateFailure) {
            try {
                return Wa.HistorySync.parseFrom(payload);
            } catch (RuntimeException parseFailure) {
                IOException failure = new IOException(
                    "history payload is neither zlib nor HistorySync protobuf",
                    parseFailure);
                failure.addSuppressed(inflateFailure);
                throw failure;
            }
        }
    }

    static byte[] inflate(byte[] deflated) throws IOException {
        try (InflaterInputStream in =
                 new InflaterInputStream(new ByteArrayInputStream(deflated));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (out.size() + read > MAX_INFLATED_BYTES) {
                    throw new IOException("history chunk exceeds "
                        + MAX_INFLATED_BYTES + " inflated bytes");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    /**
     * Verifies the deflated payload hash a notification declares, when it
     * declares one.
     */
    public static void verifyPayloadHash(
            Wa.Message.HistorySyncNotification notification, byte[] deflated)
            throws IOException {
        byte[] expected = notification.getFileSha256().toByteArray();
        if (expected.length == 0) return;
        if (!Arrays.equals(expected, Sha256.hash(deflated))) {
            throw new IOException("history payload sha256 mismatch");
        }
    }

    /**
     * Flattens a decoded chunk and extracts LID mappings, tctokens, and
     * message secrets into the persisted stores. History comes from the
     * primary phone, so its mappings are authoritative.
     */
    public static Chunk process(Wa.Message.HistorySyncNotification notification,
                                Wa.HistorySync sync,
                                IdentityManager identity,
                                MessageSecretManager secrets,
                                List<String> ownJids) {
        int mappings = 0;
        int tokens = 0;
        int secretCount = 0;

        for (Wa.PhoneNumberToLIDMapping mapping
                : sync.getPhoneNumberToLidMappingsList()) {
            if (identity.learnLidMapping(mapping.getLidJid(), mapping.getPnJid(),
                    LidMapping.Source.HISTORY_SYNC)) {
                mappings++;
            }
        }

        List<Wa.WebMessageInfo> messages = new ArrayList<>();
        for (Wa.Conversation conversation : sync.getConversationsList()) {
            String chatJid = conversation.getId();
            // Conversation identity hints first, so the tctoken below is
            // stored under the LID form when both are known.
            if (identity.learnPair(conversation.getLidJid(),
                    conversation.getPnJid(), LidMapping.Source.HISTORY_SYNC)) {
                mappings++;
            }
            if (identity.learnPair(chatJid, conversation.getPnJid(),
                    LidMapping.Source.HISTORY_SYNC)) {
                mappings++;
            }
            if (identity.learnPair(chatJid, conversation.getLidJid(),
                    LidMapping.Source.HISTORY_SYNC)) {
                mappings++;
            }
            byte[] tcToken = conversation.getTcToken().toByteArray();
            if (tcToken.length > 0 && chatJid != null
                    && identity.storePrivacyToken(chatJid, tcToken,
                        conversation.getTcTokenTimestamp(),
                        conversation.getTcTokenSenderTimestamp())) {
                tokens++;
            }
            for (Wa.HistorySyncMsg historyMsg : conversation.getMessagesList()) {
                if (!historyMsg.hasMessage()) continue;
                Wa.WebMessageInfo info = historyMsg.getMessage();
                messages.add(info);
                if (captureSecret(info, chatJid, secrets, ownJids)) {
                    secretCount++;
                }
            }
        }
        for (Wa.WebMessageInfo status : sync.getStatusV3MessagesList()) {
            messages.add(status);
            String chatJid = status.hasKey() ? status.getKey().getRemoteJid() : null;
            if (captureSecret(status, chatJid, secrets, ownJids)) {
                secretCount++;
            }
        }

        return new Chunk(notification, sync,
            List.copyOf(sync.getConversationsList()),
            List.copyOf(messages),
            List.copyOf(sync.getPushnamesList()),
            new Extraction(mappings, tokens, secretCount));
    }

    private static boolean captureSecret(Wa.WebMessageInfo info, String chatJid,
                                         MessageSecretManager secrets,
                                         List<String> ownJids) {
        if (info == null || !info.hasKey() || chatJid == null) return false;
        Wa.MessageKey key = info.getKey();
        if (!key.hasId() || key.getId().isBlank()) return false;
        String chat = key.hasRemoteJid() && !key.getRemoteJid().isBlank()
            ? key.getRemoteJid() : chatJid;
        Wa.Message message = info.hasMessage() ? info.getMessage() : null;
        long timestamp = info.getMessageTimestamp();
        byte[] secret = info.getMessageSecret().toByteArray();
        if (key.getFromMe()) {
            boolean stored = secret.length == 32
                ? secrets.captureOwnWithSecret(chat, ownJids, key.getId(),
                    message, secret, timestamp)
                : secrets.captureOwn(chat, ownJids, key.getId(), message,
                    timestamp);
            return stored;
        }
        String sender = key.hasParticipant() && !key.getParticipant().isBlank()
            ? key.getParticipant()
            : info.hasParticipant() && !info.getParticipant().isBlank()
                ? info.getParticipant() : chat;
        return secret.length == 32
            ? secrets.captureWithSecret(chat, sender, key.getId(), message,
                secret, timestamp)
            : secrets.capture(chat, sender, key.getId(), message, timestamp);
    }

    // ---- Peer request builders -------------------------------------------

    /**
     * On-demand request for up to {@code count} messages immediately before
     * the oldest known message of one chat. The answer arrives as another
     * history notification with sync type {@code ON_DEMAND}.
     */
    public static Wa.Message buildOnDemandRequest(String chatJid,
                                                  String oldestMsgId,
                                                  boolean oldestMsgFromMe,
                                                  int count,
                                                  long oldestMsgTimestampMs,
                                                  String accountLid) {
        var request = Wa.Message.PeerDataOperationRequestMessage
            .HistorySyncOnDemandRequest.newBuilder()
            .setChatJid(chatJid)
            .setOldestMsgId(oldestMsgId)
            .setOldestMsgFromMe(oldestMsgFromMe)
            .setOnDemandMsgCount(Math.max(1, count))
            .setOldestMsgTimestampMs(oldestMsgTimestampMs);
        if (accountLid != null && !accountLid.isBlank()) {
            request.setAccountLid(accountLid);
        }
        return peerRequest(
            Wa.Message.PeerDataOperationRequestType.HISTORY_SYNC_ON_DEMAND,
            Wa.Message.PeerDataOperationRequestMessage.newBuilder()
                .setHistorySyncOnDemandRequest(request));
    }

    /** Full-history on-demand request with a fresh request id. */
    public static Wa.Message buildFullHistoryRequest() {
        return buildFullHistoryRequest(UUID.randomUUID().toString());
    }

    public static Wa.Message buildFullHistoryRequest(String requestId) {
        var request = Wa.Message.PeerDataOperationRequestMessage
            .FullHistorySyncOnDemandRequest.newBuilder()
            .setRequestMetadata(Wa.Message
                .FullHistorySyncOnDemandRequestMetadata.newBuilder()
                .setRequestId(requestId))
            .setHistorySyncConfig(historySyncConfig());
        return peerRequest(
            Wa.Message.PeerDataOperationRequestType.FULL_HISTORY_SYNC_ON_DEMAND,
            Wa.Message.PeerDataOperationRequestMessage.newBuilder()
                .setFullHistorySyncOnDemandRequest(request));
    }

    /** Asks the phone to regenerate one failed history chunk. */
    public static Wa.Message buildChunkRetryRequest(
            Wa.Message.HistorySyncNotification notification,
            String chunkNotificationId) {
        var request = Wa.Message.PeerDataOperationRequestMessage
            .HistorySyncChunkRetryRequest.newBuilder()
            .setSyncType(notification.getSyncType())
            .setChunkOrder(notification.getChunkOrder())
            .setRegenerateChunk(true);
        if (chunkNotificationId != null && !chunkNotificationId.isBlank()) {
            request.setChunkNotificationId(chunkNotificationId);
        }
        return peerRequest(
            Wa.Message.PeerDataOperationRequestType.HISTORY_SYNC_CHUNK_RETRY,
            Wa.Message.PeerDataOperationRequestMessage.newBuilder()
                .setHistorySyncChunkRetryRequest(request));
    }

    /** History capabilities JaWa advertises to the primary phone. */
    public static Wa.DeviceProps.HistorySyncConfig historySyncConfig() {
        return Wa.DeviceProps.HistorySyncConfig.newBuilder()
            .setInlineInitialPayloadInE2EeMsg(true)
            .setSupportAddOnHistorySyncMigration(true)
            .setOnDemandReady(true)
            .setCompleteOnDemandReady(true)
            .build();
    }

    private static Wa.Message peerRequest(
            Wa.Message.PeerDataOperationRequestType type,
            Wa.Message.PeerDataOperationRequestMessage.Builder request) {
        return Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type
                    .PEER_DATA_OPERATION_REQUEST_MESSAGE)
                .setPeerDataOperationRequestMessage(
                    request.setPeerDataOperationRequestType(type)))
            .build();
    }

    /**
     * Full-history / chunk-retry results carried by a peer response
     * message. Placeholder results are handled by the retry manager.
     */
    public static List<RequestResponse> parseRequestResponses(Wa.Message message) {
        if (message == null || !message.hasProtocolMessage()) return List.of();
        var protocol = message.getProtocolMessage();
        if (protocol.getType() != Wa.Message.ProtocolMessage.Type
                .PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE
                || !protocol.hasPeerDataOperationRequestResponseMessage()) {
            return List.of();
        }
        List<RequestResponse> out = new ArrayList<>();
        for (var result : protocol.getPeerDataOperationRequestResponseMessage()
                .getPeerDataOperationResultList()) {
            if (result.hasFullHistorySyncOnDemandRequestResponse()) {
                var response = result.getFullHistorySyncOnDemandRequestResponse();
                out.add(new RequestResponse("full-history",
                    response.hasRequestMetadata()
                        ? response.getRequestMetadata().getRequestId() : null,
                    response.getResponseCode().getNumber(), false));
            }
            if (result.hasHistorySyncChunkRetryResponse()) {
                var response = result.getHistorySyncChunkRetryResponse();
                out.add(new RequestResponse("chunk-retry",
                    response.getRequestId(),
                    response.getResponseCode().getNumber(),
                    response.getCanRecover()));
            }
        }
        return List.copyOf(out);
    }
}
