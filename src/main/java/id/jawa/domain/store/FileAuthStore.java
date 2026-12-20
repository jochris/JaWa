package id.jawa.domain.store;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.model.SignedPreKey;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.KeyPair25519;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * File-based implementation of {@link AuthStore} persisting session credentials in plain key-value format.
 * <p>
 * Writes are performed atomically using a temporary file with {@link StandardCopyOption#ATOMIC_MOVE}
 * to prevent corruption during unexpected shutdowns or process terminations.
 */
public final class FileAuthStore implements AuthStore, IdentityStore, MessageSecretStore {

    private final Path file;

    /**
     * Creates a new file-backed auth store pointing to the specified path.
     *
     * @param file the file path for session storage
     */
    public FileAuthStore(Path file) {
        this.file = file;
    }

    @Override
    public synchronized AuthCreds load() throws IOException {
        if (!Files.exists(file)) return null;
        Map<String, String> kv = readKv();

        AuthCreds c = new AuthCreds();
        c.noiseKey = new KeyPair25519(b64(kv.get("noiseKey.priv")), b64(kv.get("noiseKey.pub")));
        c.signedIdentityKey = new KeyPair25519(
            b64(kv.get("identityKey.priv")), b64(kv.get("identityKey.pub")));
        c.signedPreKey = new SignedPreKey(
            Integer.parseInt(kv.get("signedPreKey.id")),
            new KeyPair25519(b64(kv.get("signedPreKey.priv")), b64(kv.get("signedPreKey.pub"))),
            b64(kv.get("signedPreKey.sig")));
        c.registrationId = Integer.parseInt(kv.get("registrationId"));
        c.advSecretKey = b64(kv.get("advSecretKey"));
        c.nextPreKeyId = parseIntOrDefault(kv.get("nextPreKeyId"), 1);
        c.firstUnuploadedPreKeyId = parseIntOrDefault(kv.get("firstUnuploadedPreKeyId"), 1);
        c.accountSyncCounter = parseIntOrDefault(kv.get("accountSyncCounter"), 0);
        c.account = b64Opt(kv.get("account"));
        c.meJid = kv.get("meJid");
        c.meLid = kv.get("meLid");
        c.pushName = kv.get("pushName");
        c.platform = kv.get("platform");
        return c;
    }

    @Override
    public synchronized void save(AuthCreds c) throws IOException {
        Map<String, String> kv = new LinkedHashMap<>();
        if (Files.exists(file)) {
            readKv().forEach((key, value) -> {
                if (IdentityKvCodec.isIdentityKey(key)
                        || MessageSecretKvCodec.isMessageSecretKey(key)) {
                    kv.put(key, value);
                }
            });
        }
        kv.put("noiseKey.priv", Bytes.toBase64(c.noiseKey.privateKey()));
        kv.put("noiseKey.pub", Bytes.toBase64(c.noiseKey.publicKey()));
        kv.put("identityKey.priv", Bytes.toBase64(c.signedIdentityKey.privateKey()));
        kv.put("identityKey.pub", Bytes.toBase64(c.signedIdentityKey.publicKey()));
        kv.put("signedPreKey.id", Integer.toString(c.signedPreKey.keyId()));
        kv.put("signedPreKey.priv", Bytes.toBase64(c.signedPreKey.keyPair().privateKey()));
        kv.put("signedPreKey.pub", Bytes.toBase64(c.signedPreKey.keyPair().publicKey()));
        kv.put("signedPreKey.sig", Bytes.toBase64(c.signedPreKey.signature()));
        kv.put("registrationId", Integer.toString(c.registrationId));
        kv.put("advSecretKey", Bytes.toBase64(c.advSecretKey));
        kv.put("nextPreKeyId", Integer.toString(c.nextPreKeyId));
        kv.put("firstUnuploadedPreKeyId", Integer.toString(c.firstUnuploadedPreKeyId));
        kv.put("accountSyncCounter", Integer.toString(c.accountSyncCounter));
        if (c.account != null) kv.put("account", Bytes.toBase64(c.account));
        if (c.meJid != null) kv.put("meJid", c.meJid);
        if (c.meLid != null) kv.put("meLid", c.meLid);
        if (c.pushName != null) kv.put("pushName", c.pushName);
        if (c.platform != null) kv.put("platform", c.platform);
        writeKv(kv);
    }

    @Override public synchronized List<LidMapping> loadLidMappings() throws IOException {
        return Files.exists(file) ? IdentityKvCodec.mappings(readKv()) : List.of();
    }

    @Override public synchronized void saveLidMapping(LidMapping mapping) throws IOException {
        Map<String, String> kv = Files.exists(file) ? readKv() : new LinkedHashMap<>();
        IdentityKvCodec.putMapping(kv, mapping);
        writeKv(kv);
    }

    @Override public synchronized void deleteLidMapping(String lid) throws IOException {
        if (!Files.exists(file)) return;
        Map<String, String> kv = readKv();
        if (kv.remove("lid." + lid) != null) writeKv(kv);
    }

    @Override public synchronized List<PrivacyToken> loadPrivacyTokens() throws IOException {
        return Files.exists(file) ? IdentityKvCodec.tokens(readKv()) : List.of();
    }

    @Override public synchronized void savePrivacyToken(PrivacyToken token) throws IOException {
        Map<String, String> kv = Files.exists(file) ? readKv() : new LinkedHashMap<>();
        IdentityKvCodec.putToken(kv, token);
        writeKv(kv);
    }

    @Override public synchronized void deletePrivacyToken(String jid) throws IOException {
        if (!Files.exists(file)) return;
        Map<String, String> kv = readKv();
        if (kv.remove("tctoken." + jid) != null) writeKv(kv);
    }

    @Override public synchronized List<MessageSecretRecord> loadMessageSecrets()
            throws IOException {
        return Files.exists(file) ? MessageSecretKvCodec.records(readKv()) : List.of();
    }

    @Override public synchronized void saveMessageSecret(MessageSecretRecord record)
            throws IOException {
        Map<String, String> kv = Files.exists(file) ? readKv() : new LinkedHashMap<>();
        MessageSecretKvCodec.put(kv, record);
        writeKv(kv);
    }

    @Override public synchronized void deleteMessageSecret(
            String chatJid, String senderJid, String messageId) throws IOException {
        if (!Files.exists(file)) return;
        Map<String, String> kv = readKv();
        if (kv.remove(MessageSecretKvCodec.key(chatJid, senderJid, messageId)) != null) {
            writeKv(kv);
        }
    }

    @Override
    public boolean isPaired() throws IOException {
        AuthCreds c = load();
        return c != null && c.account != null && c.meJid != null;
    }

    private Map<String, String> readKv() throws IOException {
        Map<String, String> kv = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            kv.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return kv;
    }

    private void writeKv(Map<String, String> kv) throws IOException {
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        StringBuilder sb = new StringBuilder(kv.size() * 80);
        sb.append("# JaWa session: KEEP PRIVATE\n");
        for (var e : kv.entrySet()) sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, sb.toString());
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
    }

    private static byte[] b64(String s) {
        return Bytes.fromBase64(s);
    }

    private static byte[] b64Opt(String s) {
        return s == null ? null : Bytes.fromBase64(s);
    }

    private static int parseIntOrDefault(String s, int d) {
        return s == null ? d : Integer.parseInt(s);
    }

    @Override
    public void clear() throws IOException {
        Files.deleteIfExists(file);
    }
}
