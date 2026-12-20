package id.jawa.domain.store;

import id.jawa.domain.model.MessageSecretRecord;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Atomic file-backed store for message secrets. */
public final class FileMessageSecretStore implements MessageSecretStore {
    private final Path file;

    public FileMessageSecretStore(Path file) { this.file = file; }

    @Override public synchronized List<MessageSecretRecord> loadMessageSecrets()
            throws IOException {
        return MessageSecretKvCodec.records(readKv());
    }

    @Override public synchronized void saveMessageSecret(MessageSecretRecord record)
            throws IOException {
        Map<String, String> kv = readKv();
        MessageSecretKvCodec.put(kv, record);
        writeKv(kv);
    }

    @Override public synchronized void deleteMessageSecret(
            String chatJid, String senderJid, String messageId) throws IOException {
        Map<String, String> kv = readKv();
        if (kv.remove(MessageSecretKvCodec.key(chatJid, senderJid, messageId)) != null) {
            writeKv(kv);
        }
    }

    private Map<String, String> readKv() throws IOException {
        Map<String, String> kv = new LinkedHashMap<>();
        if (!Files.exists(file)) return kv;
        for (String line : Files.readAllLines(file)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq >= 0) kv.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return kv;
    }

    private void writeKv(Map<String, String> kv) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        StringBuilder sb = new StringBuilder("# JaWa message secrets: KEEP PRIVATE\n");
        kv.forEach((key, value) -> sb.append(key).append('=').append(value).append('\n'));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString());
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
    }
}
