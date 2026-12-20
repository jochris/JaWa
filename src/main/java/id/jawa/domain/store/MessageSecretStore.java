package id.jawa.domain.store;

import id.jawa.domain.model.MessageSecretRecord;

import java.io.IOException;
import java.util.List;

/**
 * Persistence for per-message secrets used by encrypted add-ons.
 */
public interface MessageSecretStore {
    List<MessageSecretRecord> loadMessageSecrets() throws IOException;

    void saveMessageSecret(MessageSecretRecord record) throws IOException;

    void deleteMessageSecret(String chatJid, String senderJid, String messageId)
        throws IOException;

    /** Deletes every secret stored for one chat. Returns rows removed. */
    default int deleteMessageSecretsForChat(String chatJid) throws IOException {
        int removed = 0;
        for (MessageSecretRecord record : loadMessageSecrets()) {
            if (record.chatJid().equals(chatJid)) {
                deleteMessageSecret(record.chatJid(), record.senderJid(),
                    record.messageId());
                removed++;
            }
        }
        return removed;
    }
}
