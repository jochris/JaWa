package id.jawa.domain.store;

import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Atomic file-backed store for LID mappings and privacy tokens. */
public final class FileIdentityStore implements IdentityStore {
    private final Path file;

    public FileIdentityStore(Path file) { this.file = file; }

    @Override public synchronized List<LidMapping> loadLidMappings() throws IOException {
        return IdentityKvCodec.mappings(readKv());
    }

    @Override public synchronized void saveLidMapping(LidMapping mapping) throws IOException {
        Map<String, String> kv = readKv();
        IdentityKvCodec.putMapping(kv, mapping);
        writeKv(kv);
    }

    @Override public synchronized void deleteLidMapping(String lid) throws IOException {
        Map<String, String> kv = readKv();
        if (kv.remove("lid." + lid) != null) writeKv(kv);
    }

    @Override public synchronized List<PrivacyToken> loadPrivacyTokens() throws IOException {
        return IdentityKvCodec.tokens(readKv());
    }

    @Override public synchronized void savePrivacyToken(PrivacyToken token) throws IOException {
        Map<String, String> kv = readKv();
        IdentityKvCodec.putToken(kv, token);
        writeKv(kv);
    }

    @Override public synchronized void deletePrivacyToken(String jid) throws IOException {
        Map<String, String> kv = readKv();
        if (kv.remove("tctoken." + jid) != null) writeKv(kv);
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
        StringBuilder sb = new StringBuilder("# JaWa identity state: KEEP PRIVATE\n");
        kv.forEach((key, value) -> sb.append(key).append('=').append(value).append('\n'));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString());
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);
    }
}
