package id.jawa.domain.store;

import id.jawa.domain.model.MessageSecretRecord;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Non-persistent message-secret store for tests and ephemeral clients. */
public final class InMemoryMessageSecretStore implements MessageSecretStore {
    private final ConcurrentHashMap<String, MessageSecretRecord> records =
        new ConcurrentHashMap<>();

    private static String key(String chatJid, String senderJid, String messageId) {
        return chatJid + "\n" + senderJid + "\n" + messageId;
    }

    @Override public List<MessageSecretRecord> loadMessageSecrets() {
        return List.copyOf(records.values());
    }

    @Override public void saveMessageSecret(MessageSecretRecord record) {
        records.put(key(record.chatJid(), record.senderJid(), record.messageId()), record);
    }

    @Override public void deleteMessageSecret(
            String chatJid, String senderJid, String messageId) {
        records.remove(key(chatJid, senderJid, messageId));
    }
}
