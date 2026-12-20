package id.jawa.feature.messaging;

import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.domain.model.Jid;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Retry-receipt, undecryptable-message, and unavailable-placeholder helpers.
 * <p>
 * Two directions are covered:
 * <ul>
 *   <li><b>Outbound:</b> a recipient device could not decrypt a message JaWa
 *       sent and asks for a resend with a {@code receipt type="retry"}. The
 *       original message is re-encrypted for that single device only.</li>
 *   <li><b>Inbound:</b> JaWa could not decrypt (or never received ciphertext
 *       for) a message. It sends retry receipts with escalating key material
 *       and, for recoverable placeholders, asks the primary phone for a copy
 *       through a {@code PLACEHOLDER_MESSAGE_RESEND} peer-data operation.</li>
 * </ul>
 */
public final class RetryManager {

    private RetryManager() {}

    /** Why a stanza arrived without a decryptable body. */
    public enum UnavailableKind {
        /** Plain fanout placeholder; the primary phone can resend it. */
        OTHER(true),
        /** View-once content already consumed or withheld from companions. */
        VIEW_ONCE(false),
        /** Restricted chat; only the primary phone may show the message. */
        SENDER_DROP(false),
        /** Hosted business message the server could not fan out. */
        HOSTED(false),
        /** Bot message the server could not fan out. */
        BOT(false);

        private final boolean recoverable;

        UnavailableKind(boolean recoverable) {
            this.recoverable = recoverable;
        }

        /** True when a placeholder resend request is worth sending. */
        public boolean recoverable() {
            return recoverable;
        }
    }

    /** Inbound placeholder event surfaced to the application. */
    public record UnavailableMessage(String chatJid, String senderJid, String msgId,
                                     long timestamp, UnavailableKind kind,
                                     boolean resendRequested) {}

    /** Inbound decrypt-failure event surfaced to the application. */
    public record UndecryptableMessage(String chatJid, String senderJid, String msgId,
                                       long timestamp, boolean unavailable,
                                       UnavailableKind unavailableKind,
                                       boolean senderKeyMissing, String error) {}

    /**
     * Parsed retry receipt: one device asking JaWa to resend one message.
     *
     * @param chatJid logical chat the original message was sent to
     * @param requesterJid device JID that failed to decrypt
     * @param recipientJid original recipient attr, when present
     * @param msgId original message id
     * @param count retry count reported by the requester
     * @param timestamp original message timestamp reported by the requester
     * @param hasKeys whether the receipt carries a fresh pre-key bundle
     * @param group whether the chat is a group
     * @param fromMe whether the requester is one of the account's own devices
     */
    public record RetryRequest(String chatJid, String requesterJid, String recipientJid,
                               String msgId, int count, long timestamp,
                               boolean hasKeys, boolean group, boolean fromMe) {}

    /** Application fallback for messages no longer in the recent-sent cache. */
    @FunctionalInterface
    public interface MessageLookup {
        /**
         * Returns the originally sent message for a retry request, or null
         * when the application no longer has it.
         */
        Wa.Message lookup(String requesterJid, String chatJid, String msgId);
    }

    /**
     * Parses a retry receipt stanza into one request per message id. Grouped
     * receipts carry extra ids in a {@code list} child; each id is returned
     * separately so retry budgets are charged per message.
     */
    public static List<RetryRequest> parseRetryReceipt(BinaryNode receipt,
                                                       Collection<String> ownJids) {
        if (receipt == null || !"receipt".equals(receipt.tag())
                || !"retry".equals(receipt.attr("type"))) {
            return List.of();
        }
        BinaryNode retry = receipt.child("retry");
        String from = receipt.attr("from");
        if (retry == null || from == null) return List.of();

        String participant = receipt.attr("participant");
        String recipient = receipt.attr("recipient");
        boolean group = from.endsWith("@g.us");
        String requester = group && participant != null ? participant : from;
        boolean fromMe = isOwn(requester, ownJids)
            || (participant != null && isOwn(participant, ownJids));
        String chat;
        if (group) {
            chat = from;
        } else if (recipient != null && !recipient.isBlank()) {
            chat = recipient;
        } else {
            chat = IdentityManager.bare(from);
        }

        int count = parseInt(retry.attr("count"), 1);
        long timestamp = parseLong(retry.attr("t"), 0L);
        boolean hasKeys = receipt.child("keys") != null;

        List<String> ids = new ArrayList<>();
        String retryId = retry.attr("id");
        if (retryId != null && !retryId.isBlank()) ids.add(retryId);
        String receiptId = receipt.attr("id");
        if (receiptId != null && !receiptId.isBlank() && !ids.contains(receiptId)) {
            ids.add(receiptId);
        }
        BinaryNode list = receipt.child("list");
        if (list != null) {
            for (BinaryNode item : list.childrenList()) {
                if (!"item".equals(item.tag())) continue;
                String itemId = item.attr("id");
                if (itemId != null && !itemId.isBlank() && !ids.contains(itemId)) {
                    ids.add(itemId);
                }
            }
        }

        List<RetryRequest> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            out.add(new RetryRequest(chat, requester, recipient, id, count,
                timestamp, hasKeys, group, fromMe));
        }
        return List.copyOf(out);
    }

    private static boolean isOwn(String jid, Collection<String> ownJids) {
        if (jid == null || ownJids == null) return false;
        String bare = IdentityManager.bare(jid);
        return bare != null && ownJids.contains(bare);
    }

    /**
     * Classifies an inbound stanza that carries an {@code unavailable}
     * marker and no {@code enc} body. Returns empty when the stanza is not
     * an unavailable placeholder.
     */
    public static Optional<UnavailableKind> classifyUnavailable(BinaryNode message) {
        if (message == null || !"message".equals(message.tag())) return Optional.empty();
        BinaryNode unavailable = message.child("unavailable");
        if (unavailable == null) return Optional.empty();
        for (BinaryNode child : message.childrenList()) {
            if ("enc".equals(child.tag())) return Optional.empty();
        }

        String unavailableType = unavailable.attr("type");
        String subtype = message.attr("subtype");
        String type = message.attr("type");
        if ("sender_drop".equals(unavailableType)
                || "sender_drop".equals(subtype)) {
            return Optional.of(UnavailableKind.SENDER_DROP);
        }
        if ("view_once".equals(unavailableType) || "view_once".equals(type)
                || "view_once_unavailable_fanout".equals(subtype)) {
            return Optional.of(UnavailableKind.VIEW_ONCE);
        }
        if ("true".equals(message.attr("hosted"))
                || "hosted_unavailable_fanout".equals(subtype)
                || serverOf(message.attr("from")).startsWith("hosted")) {
            return Optional.of(UnavailableKind.HOSTED);
        }
        if (message.child("bot") != null
                || "bot_unavailable_fanout".equals(subtype)
                || Jid.SERVER_BOT.equals(serverOf(message.attr("from")))) {
            return Optional.of(UnavailableKind.BOT);
        }
        return Optional.of(UnavailableKind.OTHER);
    }

    private static String serverOf(String jid) {
        Jid parsed = Jid.parse(jid);
        return parsed == null ? "" : parsed.server();
    }

    /** Builds the peer-data operation asking the primary phone for a copy. */
    public static Wa.Message buildPlaceholderResendRequest(String chatJid,
                                                           String senderJid,
                                                           String msgId,
                                                           boolean fromMe) {
        Wa.MessageKey key = MessageEncoder.messageKey(chatJid, senderJid, msgId, fromMe);
        return Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setType(Wa.Message.ProtocolMessage.Type.PEER_DATA_OPERATION_REQUEST_MESSAGE)
                .setPeerDataOperationRequestMessage(
                    Wa.Message.PeerDataOperationRequestMessage.newBuilder()
                        .setPeerDataOperationRequestType(
                            Wa.Message.PeerDataOperationRequestType.PLACEHOLDER_MESSAGE_RESEND)
                        .addPlaceholderMessageResendRequest(
                            Wa.Message.PeerDataOperationRequestMessage
                                .PlaceholderMessageResendRequest.newBuilder()
                                .setMessageKey(key))))
            .build();
    }

    /**
     * Extracts recovered messages from a placeholder resend response. The
     * caller must only invoke this for responses from the account's own
     * devices; the payload is otherwise attacker-controlled.
     */
    public static List<MessageReceiver.Decoded> parsePlaceholderResponse(
            Wa.Message message, String requestId) {
        if (message == null || !message.hasProtocolMessage()) return List.of();
        var protocol = message.getProtocolMessage();
        if (protocol.getType()
                != Wa.Message.ProtocolMessage.Type.PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE
                || !protocol.hasPeerDataOperationRequestResponseMessage()) {
            return List.of();
        }
        var response = protocol.getPeerDataOperationRequestResponseMessage();
        String effectiveRequestId = requestId != null && !requestId.isBlank()
            ? requestId
            : (response.hasStanzaId() ? response.getStanzaId() : null);
        List<MessageReceiver.Decoded> out = new ArrayList<>();
        for (var result : response.getPeerDataOperationResultList()) {
            if (!result.hasPlaceholderMessageResendResponse()) continue;
            byte[] bytes = result.getPlaceholderMessageResendResponse()
                .getWebMessageInfoBytes().toByteArray();
            if (bytes.length == 0) continue;
            try {
                Wa.WebMessageInfo info = Wa.WebMessageInfo.parseFrom(bytes);
                MessageReceiver.fromWebMessageInfo(info, effectiveRequestId)
                    .ifPresent(out::add);
            } catch (InvalidProtocolBufferException ignored) {
                // Malformed recovery payloads are dropped, never surfaced.
            }
        }
        return List.copyOf(out);
    }

    /**
     * Bounded store of inbound group stanzas that failed only because the
     * sender key had not arrived yet. When the matching sender-key
     * distribution message lands, the stanza is decrypted again instead of
     * waiting for a full retry round-trip.
     */
    public static final class PendingSenderKeyMessages {
        public static final int DEFAULT_CAPACITY = 256;

        public record Pending(String groupJid, String senderJid, String msgId,
                              BinaryNode stanza, int attempts) {}

        private final int capacity;
        private final LinkedHashMap<String, Pending> pending;

        public PendingSenderKeyMessages() {
            this(DEFAULT_CAPACITY);
        }

        public PendingSenderKeyMessages(int capacity) {
            if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
            this.capacity = capacity;
            this.pending = new LinkedHashMap<>(capacity * 2, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Pending> eldest) {
                    return size() > PendingSenderKeyMessages.this.capacity;
                }
            };
        }

        private static String key(String groupJid, String senderJid, String msgId) {
            return groupJid + '\n' + IdentityManager.bare(senderJid) + '\n' + msgId;
        }

        public synchronized void put(BinaryNode stanza) {
            if (stanza == null) return;
            String group = stanza.attr("from");
            String sender = stanza.attr("participant");
            String id = stanza.attr("id");
            if (group == null || sender == null || id == null) return;
            String key = key(group, sender, id);
            Pending existing = pending.get(key);
            int attempts = existing == null ? 1 : existing.attempts() + 1;
            pending.put(key, new Pending(group, sender, id, stanza, attempts));
        }

        /** Removes and returns pending stanzas for one group sender. */
        public synchronized List<Pending> drain(String groupJid, String senderJid) {
            if (groupJid == null || senderJid == null) return List.of();
            String bareSender = IdentityManager.bare(senderJid);
            List<Pending> out = new ArrayList<>();
            pending.values().removeIf(entry -> {
                boolean match = groupJid.equals(entry.groupJid())
                    && bareSender != null
                    && bareSender.equals(IdentityManager.bare(entry.senderJid()));
                if (match) out.add(entry);
                return match;
            });
            return List.copyOf(out);
        }

        public synchronized boolean remove(String msgId) {
            if (msgId == null) return false;
            return pending.values().removeIf(entry -> msgId.equals(entry.msgId()));
        }

        public synchronized int size() {
            return pending.size();
        }

        public int capacity() {
            return capacity;
        }
    }

    public static int parseInt(String value, int fallback) {
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static long parseLong(String value, long fallback) {
        if (value == null) return fallback;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
