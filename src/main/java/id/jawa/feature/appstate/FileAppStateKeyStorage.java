package id.jawa.feature.appstate;

import id.jawa.domain.store.PersistentStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Stream;

public final class FileAppStateKeyStorage {

    private static final Logger LOG = LoggerFactory.getLogger(FileAppStateKeyStorage.class);
    private static final String SUFFIX = ".appkey";

    private final Path baseDir;
    private final PersistentStore persistentStore;
    private final ConcurrentMap<String, AppStateKey> cache = new ConcurrentHashMap<>();
    private volatile String latestIdB64;
    private volatile long latestTimestamp;

    public FileAppStateKeyStorage(Path baseDir) {
        this(baseDir, null);
    }

    public FileAppStateKeyStorage(PersistentStore persistentStore) {
        this(null, persistentStore);
    }

    public FileAppStateKeyStorage(Path baseDir, PersistentStore persistentStore) {
        this.baseDir = baseDir;
        this.persistentStore = persistentStore;
        if (baseDir != null) {
            try {
                Files.createDirectories(baseDir);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot create app-state key dir " + baseDir, e);
            }
        }
        loadAll();
    }

    private void loadAll() {
        if (persistentStore != null) {
            try {
                Map<String, byte[]> dbAppKeys = persistentStore.loadAppStateKeys();
                for (var entry : dbAppKeys.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null && entry.getValue().length == 32) {
                        try {
                            byte[] keyId = Base64.getUrlDecoder().decode(entry.getKey());
                            cache.put(entry.getKey(), new AppStateKey(keyId, entry.getValue()));
                        } catch (IllegalArgumentException ignored) {}
                    }
                }
                String latest = persistentStore.getAppStateMeta("latest_key_id");
                if (latest != null && cache.containsKey(latest)) latestIdB64 = latest;
                LOG.info("Loaded {} app-state key(s) from persistent store", cache.size());
            } catch (IOException e) {
                LOG.warn("Failed loading app-state keys from SQLite: {}", e.toString());
            }
            return;
        }

        if (baseDir != null && Files.isDirectory(baseDir)) {
            try (Stream<Path> files = Files.list(baseDir)) {
                files.filter(p -> p.getFileName().toString().endsWith(SUFFIX))
                    .forEach(this::loadOne);
            } catch (IOException e) {
                LOG.warn("Failed listing app-state key dir {}: {}", baseDir, e.toString());
            }
            try {
                Path marker = baseDir.resolve("latest.keyid");
                if (Files.isRegularFile(marker)) {
                    String latest = Files.readString(marker).trim();
                    if (cache.containsKey(latest)) latestIdB64 = latest;
                }
            } catch (IOException ignored) {}
            LOG.info("Loaded {} app-state key(s) from {}", cache.size(), baseDir);
        }
    }

    private void loadOne(Path file) {
        String filename = file.getFileName().toString();
        String idB64 = filename.substring(0, filename.length() - SUFFIX.length());
        try {
            byte[] keyId = Base64.getUrlDecoder().decode(idB64);
            byte[] keyData = Files.readAllBytes(file);
            cache.put(idB64, new AppStateKey(keyId, keyData));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Failed reading app-state key {}: {}", file, e.toString());
        }
    }

    public AppStateKey get(byte[] keyId) {
        if (keyId == null) return null;
        return cache.get(Base64.getUrlEncoder().withoutPadding().encodeToString(keyId));
    }

    public void put(AppStateKey key) {
        put(key, System.currentTimeMillis());
    }

    /** Stores a key; the one with the newest share timestamp becomes the write key. */
    public void put(AppStateKey key, long timestamp) {
        String idB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(key.keyId());
        cache.put(idB64, key);
        if (timestamp >= latestTimestamp) {
            latestTimestamp = timestamp;
            latestIdB64 = idB64;
            persistLatest(idB64);
        }
        if (persistentStore != null) {
            persistentStore.saveAppStateKey(idB64, key.keyData());
            return;
        }
        if (baseDir != null) {
            try {
                Path tmp = baseDir.resolve(idB64 + SUFFIX + ".tmp");
                Path dest = baseDir.resolve(idB64 + SUFFIX);
                Files.write(tmp, key.keyData());
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                LOG.warn("Failed persisting app-state key {}: {}", idB64, e.toString());
            }
        }
    }

    public void delete(byte[] keyId) {
        if (keyId == null) return;
        String idB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(keyId);
        cache.remove(idB64);
        if (persistentStore != null) {
            persistentStore.deleteAppStateKey(idB64);
            return;
        }
        if (baseDir != null) {
            try {
                Files.deleteIfExists(baseDir.resolve(idB64 + SUFFIX));
            } catch (IOException e) {
                LOG.warn("Failed deleting app-state key file {}: {}", idB64, e.toString());
            }
        }
    }

    /** Newest shared key, used to sign/encrypt outgoing patches; null when none known. */
    public AppStateKey latest() {
        String id = latestIdB64;
        if (id != null) {
            AppStateKey key = cache.get(id);
            if (key != null) return key;
        }
        return cache.values().stream().findFirst().orElse(null);
    }

    private void persistLatest(String idB64) {
        try {
            if (persistentStore != null) {
                persistentStore.putAppStateMeta("latest_key_id", idB64);
            } else if (baseDir != null) {
                Files.writeString(baseDir.resolve("latest.keyid"), idB64);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Failed persisting latest app-state key id: {}", e.toString());
        }
    }

    public int size() { return cache.size(); }
}
