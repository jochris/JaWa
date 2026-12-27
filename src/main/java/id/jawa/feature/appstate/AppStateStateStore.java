package id.jawa.feature.appstate;

import id.jawa.domain.store.PersistentStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persists {@link AppStateCollectionState} per collection, either as one
 * small text file per collection under a directory or in SQLite.
 * File format: line 1 version, line 2 base64url hash, then one
 * {@code indexMac=valueMac} base64url pair per live mutation.
 */
public final class AppStateStateStore {

    private static final Logger LOG = LoggerFactory.getLogger(AppStateStateStore.class);

    private final Path baseDir;
    private final PersistentStore persistentStore;
    private final Map<PatchName, AppStateCollectionState> cache = new LinkedHashMap<>();

    public AppStateStateStore(Path baseDir) {
        this(baseDir, null);
    }

    public AppStateStateStore(PersistentStore persistentStore) {
        this(null, persistentStore);
    }

    public AppStateStateStore(Path baseDir, PersistentStore persistentStore) {
        this.baseDir = baseDir;
        this.persistentStore = persistentStore;
        if (baseDir != null) {
            try {
                Files.createDirectories(baseDir);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot create app-state state dir " + baseDir, e);
            }
        }
    }

    /** Returns the stored state, or {@code null} if the collection was never synced. */
    public synchronized AppStateCollectionState load(PatchName name) {
        AppStateCollectionState cached = cache.get(name);
        if (cached != null) return cached;
        AppStateCollectionState loaded = null;
        try {
            if (persistentStore != null) {
                String[] raw = persistentStore.loadAppStateCollectionRaw(name.wire);
                if (raw != null) {
                    loaded = decode(raw[0] + "\n" + raw[1] + "\n" + raw[2]);
                }
            } else if (baseDir != null) {
                Path file = baseDir.resolve(name.wire + ".state");
                if (Files.isRegularFile(file)) {
                    loaded = decode(Files.readString(file, StandardCharsets.UTF_8));
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Failed loading app-state collection {}: {}", name.wire, e.toString());
        }
        if (loaded != null) cache.put(name, loaded);
        return loaded;
    }

    public synchronized void save(PatchName name, AppStateCollectionState state) {
        cache.put(name, state);
        try {
            if (persistentStore != null) {
                StringBuilder mutations = new StringBuilder();
                for (var entry : state.mutations().entrySet()) {
                    mutations.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
                }
                persistentStore.saveAppStateCollectionRaw(name.wire, state.version(), state.hash(),
                    mutations.toString());
            } else if (baseDir != null) {
                Path tmp = baseDir.resolve(name.wire + ".state.tmp");
                Path dest = baseDir.resolve(name.wire + ".state");
                Files.writeString(tmp, encode(state), StandardCharsets.UTF_8);
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Failed persisting app-state collection {}: {}", name.wire, e.toString());
        }
    }

    public static String encode(AppStateCollectionState state) {
        StringBuilder sb = new StringBuilder();
        sb.append(state.version()).append('\n');
        sb.append(AppStateCollectionState.b64(state.hash())).append('\n');
        for (var entry : state.mutations().entrySet()) {
            sb.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return sb.toString();
    }

    public static AppStateCollectionState decode(String text) {
        String[] lines = text.split("\n");
        if (lines.length < 2) throw new IllegalArgumentException("app-state state file too short");
        long version = Long.parseLong(lines[0].trim());
        byte[] hash = AppStateCollectionState.unb64(lines[1].trim());
        Map<String, String> mutations = new LinkedHashMap<>();
        for (int i = 2; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            mutations.put(line.substring(0, eq), line.substring(eq + 1));
        }
        return new AppStateCollectionState(version, hash, mutations);
    }
}
