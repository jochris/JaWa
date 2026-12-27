package id.jawa.feature.messaging;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.store.MessageSecretStore;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Bytes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Captures, persists, and resolves per-message secrets, and decrypts the
 * encrypted add-ons that target those messages.
 *
 * <p>Lookup tolerates the LID/PN transition: exact sender first, then the
 * mapped alternate identity, then any stored sender for the same chat and
 * message id. Decryption retries with the stored original sender when the
 * target key names the other identity form, matching whatsmeow.</p>
 */
public final class MessageSecretManager {
    private static final Logger LOG = LoggerFactory.getLogger(MessageSecretManager.class);

    private final MessageSecretStore store;
    private final IdentityManager identity;
    private final ConcurrentHashMap<String, MessageSecretRecord> byKey =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MessageSecretRecord> byChatMsg =
        new ConcurrentHashMap<>();

    public MessageSecretManager(MessageSecretStore store, IdentityManager identity) {
        this.store = store;
        this.identity = identity;
        reload();
    }

    public synchronized void reload() {
        byKey.clear();
        byChatMsg.clear();
        try {
            for (MessageSecretRecord record : store.loadMessageSecrets()) {
                if (record.hasSecret()) index(record);
            }
        } catch (IOException e) {
            LOG.warn("Failed to load persisted message secrets", e);
        }
    }

    private static String key(String chat, String sender, String msgId) {
        return chat + "\n" + sender + "\n" + msgId;
    }

    private static String chatMsgKey(String chat, String msgId) {
        return chat + "\n" + msgId;
    }

    private void index(MessageSecretRecord record) {
        byKey.put(key(record.chatJid(), record.senderJid(), record.messageId()), record);
        byChatMsg.put(chatMsgKey(record.chatJid(), record.messageId()), record);
    }

    public int size() { return byKey.size(); }

    /** Stores one record, merging poll metadata from any existing record. */
    public synchronized boolean store(MessageSecretRecord record) {
        if (record == null || !record.hasSecret()
                || record.chatJid() == null || record.senderJid() == null
                || record.messageId() == null || record.messageId().isBlank()) {
            return false;
        }
        String chat = bareChat(record.chatJid());
        String sender = IdentityManager.bare(record.senderJid());
        if (chat == null || sender == null) return false;
        MessageSecretRecord normalized = new MessageSecretRecord(chat, sender,
            record.messageId(), record.secret(), record.timestamp(),
            record.pollName(), record.pollOptions(), record.selectableOptionsCount());
        MessageSecretRecord existing = byKey.get(key(chat, sender, record.messageId()));
        if (existing != null && !normalized.hasPoll() && existing.hasPoll()) {
            normalized = new MessageSecretRecord(chat, sender, record.messageId(),
                normalized.secret(),
                normalized.timestamp() > 0 ? normalized.timestamp() : existing.timestamp(),
                existing.pollName(), existing.pollOptions(),
                existing.selectableOptionsCount());
        }
        try {
            store.saveMessageSecret(normalized);
        } catch (IOException e) {
            LOG.warn("Failed to persist message secret for {}", record.messageId(), e);
            return false;
        }
        index(normalized);
        return true;
    }

    /**
     * Captures the secret (and poll metadata) carried by a sent or received
     * message. Returns true when a secret was stored.
     */
    public boolean capture(String chatJid, String senderJid, String msgId,
                           Wa.Message message, long timestamp) {
        if (message == null || msgId == null) return false;
        byte[] secret = secretOfLayers(message);
        return captureWithSecret(chatJid, senderJid, msgId, message, secret,
            timestamp);
    }

    /**
     * Captures a secret carried outside the message body, as history sync
     * does in {@code WebMessageInfo.messageSecret}, keeping poll metadata
     * from the message itself.
     */
    public boolean captureWithSecret(String chatJid, String senderJid,
                                     String msgId, Wa.Message message,
                                     byte[] secret, long timestamp) {
        if (msgId == null || secret == null || secret.length != 32) return false;
        Wa.Message inner = unwrap(message);
        Wa.Message.PollCreationMessage poll = pollOf(inner);
        List<String> options = new ArrayList<>();
        String pollName = null;
        int selectable = 0;
        if (poll != null) {
            pollName = poll.hasName() ? poll.getName() : null;
            selectable = poll.getSelectableOptionsCount();
            for (var option : poll.getOptionsList()) options.add(option.getOptionName());
        }
        return store(new MessageSecretRecord(chatJid, senderJid, msgId, secret,
            timestamp, pollName, options, selectable));
    }

    /** Captures under both own identity forms so either lookup form hits. */
    public boolean captureOwn(String chatJid, List<String> ownJids, String msgId,
                              Wa.Message message, long timestamp) {
        boolean stored = false;
        for (String own : new LinkedHashSet<>(ownJids)) {
            if (own != null && capture(chatJid, own, msgId, message, timestamp)) {
                stored = true;
            }
        }
        return stored;
    }

    /** Own-message variant of {@link #captureWithSecret}. */
    public boolean captureOwnWithSecret(String chatJid, List<String> ownJids,
                                        String msgId, Wa.Message message,
                                        byte[] secret, long timestamp) {
        boolean stored = false;
        for (String own : new LinkedHashSet<>(ownJids)) {
            if (own != null && captureWithSecret(chatJid, own, msgId, message,
                    secret, timestamp)) {
                stored = true;
            }
        }
        return stored;
    }

    public Optional<MessageSecretRecord> find(String chatJid, String senderJid,
                                              String msgId) {
        String chat = bareChat(chatJid);
        if (chat == null || msgId == null) return Optional.empty();
        for (String candidate : senderCandidates(senderJid)) {
            MessageSecretRecord record = byKey.get(key(chat, candidate, msgId));
            if (record != null) return Optional.of(record);
        }
        return Optional.ofNullable(byChatMsg.get(chatMsgKey(chat, msgId)));
    }

    private List<String> senderCandidates(String senderJid) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String bare = IdentityManager.bare(senderJid);
        if (bare == null) return List.of();
        out.add(bare);
        if (identity != null) {
            identity.pnForLid(bare).ifPresent(out::add);
            identity.lidForPn(bare).ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    public synchronized boolean delete(String chatJid, String senderJid, String msgId) {
        Optional<MessageSecretRecord> found = find(chatJid, senderJid, msgId);
        if (found.isEmpty()) return false;
        return deleteRecord(found.get());
    }

    /** Deletes every identity-form record for one message (revoke cleanup). */
    public synchronized int deleteMessage(String chatJid, String msgId) {
        String chat = bareChat(chatJid);
        if (chat == null || msgId == null) return 0;
        int removed = 0;
        for (MessageSecretRecord record : List.copyOf(byKey.values())) {
            if (record.chatJid().equals(chat) && record.messageId().equals(msgId)
                    && deleteRecord(record)) {
                removed++;
            }
        }
        return removed;
    }

    public synchronized int deleteChat(String chatJid) {
        String chat = bareChat(chatJid);
        if (chat == null) return 0;
        int removed = 0;
        for (MessageSecretRecord record : List.copyOf(byKey.values())) {
            if (record.chatJid().equals(chat) && deleteRecord(record)) removed++;
        }
        return removed;
    }

    /** Prunes records older than the cutoff epoch second. Returns rows removed. */
    public synchronized int pruneOlderThan(long cutoffEpochSec) {
        int removed = 0;
        for (MessageSecretRecord record : List.copyOf(byKey.values())) {
            if (record.timestamp() > 0 && record.timestamp() < cutoffEpochSec
                    && deleteRecord(record)) {
                removed++;
            }
        }
        return removed;
    }

    private boolean deleteRecord(MessageSecretRecord record) {
        try {
            store.deleteMessageSecret(record.chatJid(), record.senderJid(),
                record.messageId());
        } catch (IOException e) {
            LOG.warn("Failed to delete message secret for {}", record.messageId(), e);
            return false;
        }
        byKey.remove(key(record.chatJid(), record.senderJid(), record.messageId()));
        byChatMsg.remove(chatMsgKey(record.chatJid(), record.messageId()), record);
        // Another identity-form record may still cover this chat/message.
        byKey.values().stream()
            .filter(r -> r.chatJid().equals(record.chatJid())
                && r.messageId().equals(record.messageId()))
            .findFirst()
            .ifPresent(r -> byChatMsg.put(
                chatMsgKey(r.chatJid(), r.messageId()), r));
        return true;
    }

    // ---- Add-on decryption -------------------------------------------------

    /**
     * Decrypts an encrypted add-on message when the parent secret is known.
     *
     * @param chatJid chat the add-on arrived in
     * @param modifierJid sender of the add-on (voter, reactor, editor)
     * @param ownJids own identity forms, used when the target key is fromMe
     * @param message decrypted outer message carrying the add-on
     */
    public Optional<DecryptedAddon> decryptAddon(String chatJid, String modifierJid,
                                                 List<String> ownJids,
                                                 Wa.Message message) {
        if (message == null) return Optional.empty();
        Wa.Message inner = unwrap(message);
        String modifier = IdentityManager.bare(modifierJid);
        if (modifier == null) return Optional.empty();
        try {
            if (inner.hasPollUpdateMessage()) {
                var update = inner.getPollUpdateMessage();
                Target target = target(chatJid, modifier, ownJids,
                    update.getPollCreationMessageKey());
                return withSecret(target, modifier, (record, origSender) -> {
                    Wa.Message.PollVoteMessage vote = MessageSecretCrypto.decryptPollVote(
                        record.secret(), target.msgId(), origSender, modifier,
                        update.getVote().getEncPayload().toByteArray(),
                        update.getVote().getEncIv().toByteArray());
                    List<byte[]> hashes = new ArrayList<>();
                    List<String> hexHashes = new ArrayList<>();
                    for (var hash : vote.getSelectedOptionsList()) {
                        hashes.add(hash.toByteArray());
                        hexHashes.add(Bytes.toHex(hash.toByteArray()));
                    }
                    return DecryptedAddon.pollVote(target.chat(), origSender,
                        target.msgId(),
                        MessageSecretCrypto.resolvePollOptions(hashes, record.pollOptions()),
                        hexHashes);
                });
            }
            if (inner.hasEncReactionMessage()) {
                var enc = inner.getEncReactionMessage();
                Target target = target(chatJid, modifier, ownJids,
                    enc.getTargetMessageKey());
                return withSecret(target, modifier, (record, origSender) ->
                    DecryptedAddon.reaction(target.chat(), origSender, target.msgId(),
                        MessageSecretCrypto.decryptReaction(record.secret(),
                            target.msgId(), origSender, modifier, enc)));
            }
            if (inner.hasEncCommentMessage()) {
                var enc = inner.getEncCommentMessage();
                Target target = target(chatJid, modifier, ownJids,
                    enc.getTargetMessageKey());
                return withSecret(target, modifier, (record, origSender) ->
                    DecryptedAddon.message(DecryptedAddon.Kind.ENC_COMMENT,
                        target.chat(), origSender, target.msgId(),
                        MessageSecretCrypto.decryptComment(record.secret(),
                            target.msgId(), origSender, modifier, enc)));
            }
            if (inner.hasEncEventResponseMessage()) {
                var enc = inner.getEncEventResponseMessage();
                Target target = target(chatJid, modifier, ownJids,
                    enc.getEventCreationMessageKey());
                return withSecret(target, modifier, (record, origSender) ->
                    DecryptedAddon.eventResponse(target.chat(), origSender,
                        target.msgId(),
                        MessageSecretCrypto.decryptEventResponse(record.secret(),
                            target.msgId(), origSender, modifier, enc)));
            }
            if (inner.hasSecretEncryptedMessage()) {
                var enc = inner.getSecretEncryptedMessage();
                MessageSecretCrypto.UseCase useCase = MessageSecretCrypto.useCaseFor(enc);
                if (useCase == null) return Optional.empty();
                Target target = target(chatJid, modifier, ownJids,
                    enc.getTargetMessageKey());
                DecryptedAddon.Kind kind = useCase == MessageSecretCrypto.UseCase.EVENT_EDIT
                    ? DecryptedAddon.Kind.EVENT_EDIT
                    : DecryptedAddon.Kind.MESSAGE_EDIT;
                return withSecret(target, modifier, (record, origSender) ->
                    DecryptedAddon.message(kind, target.chat(), origSender,
                        target.msgId(),
                        MessageSecretCrypto.decryptSecretEncrypted(record.secret(),
                            target.msgId(), origSender, modifier, enc)));
            }
        } catch (RuntimeException e) {
            LOG.debug("Encrypted add-on decrypt failed in {}: {}", chatJid, e.toString());
        }
        return Optional.empty();
    }

    private record Target(String chat, String sender, String msgId) {}

    private interface DecryptAttempt {
        DecryptedAddon run(MessageSecretRecord record, String origSender);
    }

    private Optional<DecryptedAddon> withSecret(Target target, String modifier,
                                                DecryptAttempt attempt) {
        if (target == null || target.msgId() == null || target.msgId().isBlank()) {
            return Optional.empty();
        }
        Optional<MessageSecretRecord> found =
            find(target.chat(), target.sender(), target.msgId());
        if (found.isEmpty()) {
            LOG.debug("No message secret for {} in {}", target.msgId(), target.chat());
            return Optional.empty();
        }
        MessageSecretRecord record = found.get();
        LinkedHashSet<String> origSenders = new LinkedHashSet<>();
        if (target.sender() != null) origSenders.addAll(senderCandidates(target.sender()));
        origSenders.add(record.senderJid());
        RuntimeException last = null;
        for (String origSender : origSenders) {
            try {
                return Optional.of(attempt.run(record, origSender));
            } catch (RuntimeException e) {
                last = e;
            }
        }
        if (last != null) throw last;
        return Optional.empty();
    }

    private Target target(String chatJid, String modifier, List<String> ownJids,
                          Wa.MessageKey key) {
        if (key == null || !key.hasId()) return null;
        String chat = bareChat(key.hasRemoteJid() && !key.getRemoteJid().isBlank()
            ? key.getRemoteJid() : chatJid);
        String sender;
        if (key.getFromMe()) {
            sender = ownJids == null || ownJids.isEmpty()
                ? modifier : IdentityManager.bare(ownJids.get(0));
            // Prefer the own form matching the modifier's server when the
            // add-on is our own device sync; otherwise keep the first form
            // and let senderCandidates expand to the alternate.
            if (ownJids != null) {
                for (String own : ownJids) {
                    String bareOwn = IdentityManager.bare(own);
                    if (bareOwn != null && bareOwn.equals(modifier)) sender = bareOwn;
                }
            }
        } else if (key.hasParticipant() && !key.getParticipant().isBlank()) {
            sender = IdentityManager.bare(key.getParticipant());
        } else if (chat != null && IdentityManager.validUserJid(chat)) {
            sender = chat;
        } else {
            sender = modifier;
        }
        return new Target(chat, sender, key.getId());
    }

    // ---- Message shape helpers ---------------------------------------------

    public static Wa.Message unwrap(Wa.Message message) {
        Wa.Message current = message;
        boolean unwrapped = true;
        while (unwrapped && current != null) {
            unwrapped = false;
            if (current.hasEphemeralMessage()
                    && current.getEphemeralMessage().hasMessage()) {
                current = current.getEphemeralMessage().getMessage();
                unwrapped = true;
            } else if (current.hasViewOnceMessage()
                    && current.getViewOnceMessage().hasMessage()) {
                current = current.getViewOnceMessage().getMessage();
                unwrapped = true;
            } else if (current.hasViewOnceMessageV2()
                    && current.getViewOnceMessageV2().hasMessage()) {
                current = current.getViewOnceMessageV2().getMessage();
                unwrapped = true;
            } else if (current.hasDocumentWithCaptionMessage()
                    && current.getDocumentWithCaptionMessage().hasMessage()) {
                current = current.getDocumentWithCaptionMessage().getMessage();
                unwrapped = true;
            } else if (current.hasDeviceSentMessage()
                    && current.getDeviceSentMessage().hasMessage()) {
                current = current.getDeviceSentMessage().getMessage();
                unwrapped = true;
            } else if (current.hasEditedMessage()
                    && current.getEditedMessage().hasMessage()) {
                current = current.getEditedMessage().getMessage();
                unwrapped = true;
            } else if (current.hasPollCreationMessageV4()
                    && current.getPollCreationMessageV4().hasMessage()) {
                current = current.getPollCreationMessageV4().getMessage();
                unwrapped = true;
            } else if (current.hasBotInvokeMessage()
                    && current.getBotInvokeMessage().hasMessage()) {
                current = current.getBotInvokeMessage().getMessage();
                unwrapped = true;
            } else if (current.hasBotForwardedMessage()
                    && current.getBotForwardedMessage().hasMessage()) {
                current = current.getBotForwardedMessage().getMessage();
                unwrapped = true;
            }
        }
        return current;
    }

    public static byte[] secretOfLayers(Wa.Message message) {
        Wa.Message current = message;
        while (current != null) {
            byte[] secret = secretOf(current);
            if (secret != null) return secret;
            current = innerOf(current);
        }
        return null;
    }

    private static Wa.Message innerOf(Wa.Message message) {
        if (message.hasEphemeralMessage()
                && message.getEphemeralMessage().hasMessage()) {
            return message.getEphemeralMessage().getMessage();
        }
        if (message.hasViewOnceMessage()
                && message.getViewOnceMessage().hasMessage()) {
            return message.getViewOnceMessage().getMessage();
        }
        if (message.hasViewOnceMessageV2()
                && message.getViewOnceMessageV2().hasMessage()) {
            return message.getViewOnceMessageV2().getMessage();
        }
        if (message.hasDocumentWithCaptionMessage()
                && message.getDocumentWithCaptionMessage().hasMessage()) {
            return message.getDocumentWithCaptionMessage().getMessage();
        }
        if (message.hasDeviceSentMessage()
                && message.getDeviceSentMessage().hasMessage()) {
            return message.getDeviceSentMessage().getMessage();
        }
        if (message.hasEditedMessage()
                && message.getEditedMessage().hasMessage()) {
            return message.getEditedMessage().getMessage();
        }
        if (message.hasPollCreationMessageV4()
                && message.getPollCreationMessageV4().hasMessage()) {
            return message.getPollCreationMessageV4().getMessage();
        }
        if (message.hasBotInvokeMessage()
                && message.getBotInvokeMessage().hasMessage()) {
            return message.getBotInvokeMessage().getMessage();
        }
        if (message.hasBotForwardedMessage()
                && message.getBotForwardedMessage().hasMessage()) {
            return message.getBotForwardedMessage().getMessage();
        }
        return null;
    }

    public static byte[] secretOf(Wa.Message message) {
        if (message == null || !message.hasMessageContextInfo()) return null;
        var secret = message.getMessageContextInfo().getMessageSecret();
        return secret.isEmpty() ? null : secret.toByteArray();
    }

    public static Wa.Message.PollCreationMessage pollOf(Wa.Message message) {
        if (message == null) return null;
        if (message.hasPollCreationMessage()) return message.getPollCreationMessage();
        if (message.hasPollCreationMessageV2()) return message.getPollCreationMessageV2();
        if (message.hasPollCreationMessageV3()) return message.getPollCreationMessageV3();
        if (message.hasPollCreationMessageV5()) return message.getPollCreationMessageV5();
        if (message.hasPollCreationMessageV6()) return message.getPollCreationMessageV6();
        if (message.hasPollCreationMessageV4()
                && message.getPollCreationMessageV4().hasMessage()) {
            return pollOf(message.getPollCreationMessageV4().getMessage());
        }
        return null;
    }

    public static boolean isPollCreation(Wa.Message message) {
        return pollOf(unwrap(message)) != null;
    }

    static String bareChat(String chatJid) {
        if (chatJid == null || chatJid.isBlank()) return null;
        String trimmed = chatJid.trim();
        if (trimmed.endsWith("@g.us") || trimmed.endsWith("@newsletter")
                || trimmed.endsWith("@broadcast")) {
            return trimmed;
        }
        String bare = IdentityManager.bare(trimmed);
        return bare != null ? bare : trimmed;
    }

    static boolean isGroupChat(String chatJid) {
        return chatJid != null && chatJid.endsWith("@g.us");
    }

    static String bareUser(String jid) {
        Jid parsed = jid == null ? null : Jid.parse(jid);
        return parsed == null ? IdentityManager.bare(jid) : parsed.toBareString();
    }
}
