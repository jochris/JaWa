package id.jawa.feature.signal;

import id.jawa.domain.model.KyberPreKey;
import id.jawa.domain.store.PersistentStore;
import id.jawa.protocol.crypto.Curve25519;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class KyberPreKeyStore {

    private static final Logger LOG = LoggerFactory.getLogger(KyberPreKeyStore.class);
    private static final String META_KEY = "kyber-prekeys-v1";
    private static final int ID_BORDER = 16_777_215;

    private final Path file;
    private final PersistentStore persistentStore;
    private final TreeMap<Integer, KyberPreKey> keys = new TreeMap<>();
    private int nextId = 1;
    private boolean uploaded;

    public KyberPreKeyStore(Path signalDir) {
        this(signalDir == null ? null : signalDir.resolve("kyber-prekeys.kv"), null);
    }

    public KyberPreKeyStore(PersistentStore persistentStore) {
        this(null, persistentStore);
    }

    private KyberPreKeyStore(Path file, PersistentStore persistentStore) {
        this.file = file;
        this.persistentStore = persistentStore;
        load();
    }

    public synchronized KyberPreKey get(int keyId) {
        return keys.get(keyId);
    }

    public synchronized KyberPreKey consume(int keyId) {
        KyberPreKey key = keys.get(keyId);
        if (key == null) return null;
        if (!key.lastResort()) {
            keys.remove(keyId);
            save();
        }
        return key;
    }

    public synchronized KyberPreKey latestLastResort() {
        return keys.values().stream()
            .filter(KyberPreKey::lastResort)
            .max(Comparator.comparingInt(KyberPreKey::keyId))
            .orElse(null);
    }

    public synchronized List<KyberPreKey> oneTimeKeys() {
        List<KyberPreKey> out = new ArrayList<>();
        for (KyberPreKey key : keys.values()) {
            if (!key.lastResort()) out.add(key);
        }
        return out;
    }

    public synchronized int oneTimeCount() {
        int count = 0;
        for (KyberPreKey key : keys.values()) {
            if (!key.lastResort()) count++;
        }
        return count;
    }

    public synchronized boolean uploaded() {
        return uploaded;
    }

    public synchronized void markUploaded() {
        uploaded = true;
        save();
    }

    public synchronized List<KyberPreKey> ensureKeys(byte[] identityPrivateKey, int oneTimeCount) {
        List<KyberPreKey> created = new ArrayList<>();
        if (latestLastResort() == null) {
            created.add(create(identityPrivateKey, true));
        }
        while (oneTimeCount() < oneTimeCount) {
            created.add(create(identityPrivateKey, false));
        }
        if (!created.isEmpty()) save();
        return created;
    }

    private KyberPreKey create(byte[] identityPrivateKey, boolean lastResort) {
        int keyId = nextId;
        nextId = nextId + 1 >= ID_BORDER ? 1 : nextId + 1;
        MlKem1024.KeyPair pair = MlKem1024.generateKeyPair();
        byte[] signature = Curve25519.sign(identityPrivateKey, pair.publicKey());
        KyberPreKey key = new KyberPreKey(keyId, pair.publicKey(), pair.privateKey(),
            signature, lastResort);
        keys.put(keyId, key);
        return key;
    }

    private void load() {
        String raw = null;
        try {
            if (persistentStore != null) {
                raw = persistentStore.getAppStateMeta(META_KEY);
            } else if (file != null && Files.isRegularFile(file)) {
                raw = Files.readString(file, StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            LOG.warn("Failed reading Kyber pre-keys: {}", e.toString());
            return;
        }
        if (raw == null || raw.isBlank()) return;
        for (String line : raw.split("\n")) {
            String[] parts = line.trim().split(" ");
            if (parts.length == 2 && "next".equals(parts[0])) {
                nextId = parseInt(parts[1], 1);
            } else if (parts.length == 2 && "uploaded".equals(parts[0])) {
                uploaded = Boolean.parseBoolean(parts[1]);
            } else if (parts.length == 6 && "key".equals(parts[0])) {
                try {
                    int keyId = Integer.parseInt(parts[1]);
                    boolean lastResort = Boolean.parseBoolean(parts[2]);
                    byte[] publicKey = Base64.getDecoder().decode(parts[3]);
                    byte[] privateKey = Base64.getDecoder().decode(parts[4]);
                    byte[] signature = Base64.getDecoder().decode(parts[5]);
                    if (publicKey.length == MlKem1024.PUBLIC_KEY_BYTES
                            && privateKey.length == MlKem1024.PRIVATE_KEY_BYTES
                            && signature.length == 64) {
                        keys.put(keyId, new KyberPreKey(keyId, publicKey, privateKey,
                            signature, lastResort));
                    }
                } catch (IllegalArgumentException e) {
                    LOG.warn("Skipping malformed Kyber pre-key record");
                }
            }
        }
        if (!keys.isEmpty()) {
            LOG.info("Loaded {} Kyber pre-key(s)", keys.size());
        }
    }

    private void save() {
        StringBuilder out = new StringBuilder();
        out.append("next ").append(nextId).append('\n');
        out.append("uploaded ").append(uploaded).append('\n');
        for (Map.Entry<Integer, KyberPreKey> entry : keys.entrySet()) {
            KyberPreKey key = entry.getValue();
            out.append("key ").append(key.keyId()).append(' ')
                .append(key.lastResort()).append(' ')
                .append(Base64.getEncoder().encodeToString(key.publicKey())).append(' ')
                .append(Base64.getEncoder().encodeToString(key.privateKey())).append(' ')
                .append(Base64.getEncoder().encodeToString(key.signature())).append('\n');
        }
        String raw = out.toString();
        if (persistentStore != null) {
            persistentStore.putAppStateMeta(META_KEY, raw);
            return;
        }
        if (file == null) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, raw, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot persist Kyber pre-keys", e);
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
