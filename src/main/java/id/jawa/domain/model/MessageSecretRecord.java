package id.jawa.domain.model;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Persisted per-message secret from {@code MessageContextInfo.messageSecret}.
 *
 * <p>The secret decrypts encrypted add-ons that target the message: poll
 * votes, encrypted reactions/comments, event responses, and secret-encrypted
 * edits. Poll metadata is kept alongside the secret so vote option hashes can
 * be resolved back to option names after a restart.</p>
 */
public record MessageSecretRecord(String chatJid, String senderJid, String messageId,
                                  byte[] secret, long timestamp,
                                  String pollName, List<String> pollOptions,
                                  int selectableOptionsCount) {

    public MessageSecretRecord {
        Objects.requireNonNull(chatJid, "chatJid");
        Objects.requireNonNull(senderJid, "senderJid");
        Objects.requireNonNull(messageId, "messageId");
        secret = secret == null ? new byte[0] : Arrays.copyOf(secret, secret.length);
        pollOptions = pollOptions == null ? List.of() : List.copyOf(pollOptions);
    }

    public MessageSecretRecord(String chatJid, String senderJid, String messageId,
                               byte[] secret, long timestamp) {
        this(chatJid, senderJid, messageId, secret, timestamp, null, List.of(), 0);
    }

    @Override public byte[] secret() {
        return Arrays.copyOf(secret, secret.length);
    }

    public boolean hasSecret() {
        return secret.length == 32;
    }

    public boolean hasPoll() {
        return !pollOptions.isEmpty();
    }

    public MessageSecretRecord withSender(String newSenderJid) {
        return new MessageSecretRecord(chatJid, newSenderJid, messageId, secret,
            timestamp, pollName, pollOptions, selectableOptionsCount);
    }
}
