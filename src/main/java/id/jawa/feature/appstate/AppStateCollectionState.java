package id.jawa.feature.appstate;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Persisted syncd state for one collection: current version, the 128-byte
 * LtHash of all live mutation value MACs, and the indexMac -> valueMac map
 * needed to subtract replaced/removed mutations from the hash when writing.
 * Keys and values in {@code mutations} are base64url without padding.
 */
public record AppStateCollectionState(long version, byte[] hash, Map<String, String> mutations) {

    public static final int HASH_LENGTH = 128;

    public AppStateCollectionState {
        if (hash == null || hash.length != HASH_LENGTH) {
            throw new IllegalArgumentException("app-state hash must be " + HASH_LENGTH + " bytes");
        }
        hash = hash.clone();
        mutations = mutations == null ? new LinkedHashMap<>() : new LinkedHashMap<>(mutations);
    }

    public static AppStateCollectionState empty() {
        return new AppStateCollectionState(0, new byte[HASH_LENGTH], new LinkedHashMap<>());
    }

    public static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static byte[] unb64(String s) {
        return Base64.getUrlDecoder().decode(s);
    }
}
