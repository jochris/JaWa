package id.jawa.feature.identity;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.store.IdentityStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe LID mapping and tctoken lifecycle manager.
 *
 * <p>Anti-poisoning rule: unauthenticated stanza attributes never create a
 * mapping. Authenticated-message hints may create a missing mapping, but may
 * never overwrite or contradict an existing mapping. Only authoritative
 * sources (manual input, USync, blocklist, own identity) may replace one.</p>
 */
public final class IdentityManager {
    private static final Logger LOG = LoggerFactory.getLogger(IdentityManager.class);
    public static final long TC_TOKEN_BUCKET_SECONDS = 604_800L;
    public static final int TC_TOKEN_NUM_BUCKETS = 4;

    private final IdentityStore store;
    private final ConcurrentHashMap<String, LidMapping> byLid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> lidByPn = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PrivacyToken> tokens = new ConcurrentHashMap<>();

    public IdentityManager(IdentityStore store) {
        this.store = store;
        reload();
    }

    public synchronized void reload() {
        byLid.clear();
        lidByPn.clear();
        tokens.clear();
        try {
            for (LidMapping mapping : store.loadLidMappings()) {
                if (validPair(mapping.lid(), mapping.pn())) index(mapping);
            }
            for (PrivacyToken token : store.loadPrivacyTokens()) {
                if (validUserJid(token.jid())) tokens.put(bare(token.jid()), token);
            }
        } catch (IOException e) {
            LOG.warn("Failed to load persisted identity state", e);
        }
    }

    public Optional<String> pnForLid(String lid) {
        String bare = bare(lid);
        LidMapping mapping = bare == null ? null : byLid.get(bare);
        return mapping == null ? Optional.empty() : Optional.of(mapping.pn());
    }

    public Optional<String> lidForPn(String pn) {
        String bare = bare(pn);
        return bare == null ? Optional.empty() : Optional.ofNullable(lidByPn.get(bare));
    }

    public Map<String, String> lidToPnSnapshot() {
        ConcurrentHashMap<String, String> out = new ConcurrentHashMap<>();
        byLid.forEach((lid, mapping) -> out.put(lid, mapping.pn()));
        return Map.copyOf(out);
    }

    public synchronized boolean learnLidMapping(String lid, String pn, LidMapping.Source source) {
        return learnLidMapping(lid, pn, source, System.currentTimeMillis() / 1000L);
    }

    public synchronized boolean learnLidMapping(String lid, String pn,
                                                LidMapping.Source source, long now) {
        if (source == null || source == LidMapping.Source.UNTRUSTED_STANZA) return false;
        String bareLid = bare(lid);
        String barePn = bare(pn);
        if (!validPair(bareLid, barePn)) return false;

        LidMapping existing = byLid.get(bareLid);
        String reverseLid = lidByPn.get(barePn);
        boolean conflict = (existing != null && !existing.pn().equals(barePn))
            || (reverseLid != null && !reverseLid.equals(bareLid));
        if (conflict && !source.authoritative()) {
            LOG.warn("Rejected conflicting LID mapping from {}: {} -> {}", source, bareLid, barePn);
            return false;
        }
        if (existing != null && existing.pn().equals(barePn)
                && existing.source().authoritative() && !source.authoritative()) {
            return true;
        }
        LidMapping mapping = new LidMapping(bareLid, barePn, source, now);
        try {
            store.saveLidMapping(mapping);
        } catch (IOException e) {
            LOG.warn("Failed to persist LID mapping {} -> {}", bareLid, barePn, e);
            return false;
        }
        if (existing != null && !existing.pn().equals(barePn)) lidByPn.remove(existing.pn(), bareLid);
        if (reverseLid != null && !reverseLid.equals(bareLid)) {
            byLid.remove(reverseLid);
            try { store.deleteLidMapping(reverseLid); } catch (IOException ignored) {}
        }
        index(mapping);
        migrateTokenKey(barePn, bareLid);
        return true;
    }

    /** Learns a pair whose argument order may be PN/LID or LID/PN. */
    public boolean learnPair(String a, String b, LidMapping.Source source) {
        if (isLid(a) && isPn(b)) return learnLidMapping(a, b, source);
        if (isPn(a) && isLid(b)) return learnLidMapping(b, a, source);
        return false;
    }

    private void index(LidMapping mapping) {
        byLid.put(mapping.lid(), mapping);
        lidByPn.put(mapping.pn(), mapping.lid());
    }

    /** Storage key prefers LID, matching WhatsApp Web tctoken storage. */
    public String tokenStorageJid(String jid) {
        String bare = bare(jid);
        if (bare == null || !validUserJid(bare)) return null;
        if (isLid(bare)) return bare;
        return lidByPn.getOrDefault(bare, bare);
    }

    public synchronized boolean storePrivacyToken(String jid, byte[] token, long timestamp) {
        return storePrivacyToken(jid, token, timestamp, 0L);
    }

    /**
     * Stores a received token with the sender-side issuance timestamp
     * history sync carries, so bucket re-issuance does not restart.
     * Older tokens never replace newer ones.
     */
    public synchronized boolean storePrivacyToken(String jid, byte[] token,
                                                  long timestamp,
                                                  long senderTimestamp) {
        String key = tokenStorageJid(jid);
        if (key == null || token == null || token.length == 0 || timestamp <= 0) return false;
        PrivacyToken existing = tokens.get(key);
        if (existing != null && existing.hasToken() && timestamp < existing.timestamp()) return false;
        long mergedSender = Math.max(senderTimestamp,
            existing == null ? 0 : existing.senderTimestamp());
        return saveToken(new PrivacyToken(key, token, timestamp, mergedSender));
    }

    public synchronized boolean recordTokenIssuance(String jid, long now) {
        String key = tokenStorageJid(jid);
        if (key == null) return false;
        PrivacyToken existing = tokens.get(key);
        if (existing == null) {
            return saveToken(new PrivacyToken(key, new byte[0], now, now));
        }
        return saveToken(new PrivacyToken(key, existing.token(), existing.timestamp(), now));
    }

    private boolean saveToken(PrivacyToken token) {
        try {
            store.savePrivacyToken(token);
            tokens.put(token.jid(), token);
            return true;
        } catch (IOException e) {
            LOG.warn("Failed to persist privacy token for {}", token.jid(), e);
            return false;
        }
    }

    private void migrateTokenKey(String pn, String lid) {
        PrivacyToken pnToken = tokens.remove(pn);
        if (pnToken == null) return;
        PrivacyToken lidToken = tokens.get(lid);
        PrivacyToken merged = mergeTokens(lid, lidToken, pnToken);
        try {
            store.deletePrivacyToken(pn);
            store.savePrivacyToken(merged);
            tokens.put(lid, merged);
        } catch (IOException e) {
            tokens.put(pn, pnToken);
            LOG.warn("Failed to migrate privacy token {} -> {}", pn, lid, e);
        }
    }

    private static PrivacyToken mergeTokens(String jid, PrivacyToken a, PrivacyToken b) {
        if (a == null) return new PrivacyToken(jid, b.token(), b.timestamp(), b.senderTimestamp());
        PrivacyToken newest = b.timestamp() > a.timestamp() ? b : a;
        return new PrivacyToken(jid, newest.token(), newest.timestamp(),
            Math.max(a.senderTimestamp(), b.senderTimestamp()));
    }

    public Optional<PrivacyToken> validPrivacyToken(String jid) {
        return validPrivacyToken(jid, System.currentTimeMillis() / 1000L);
    }

    public Optional<PrivacyToken> validPrivacyToken(String jid, long now) {
        String key = tokenStorageJid(jid);
        if (key == null) return Optional.empty();
        PrivacyToken token = tokens.get(key);
        if (token == null && !key.equals(bare(jid))) token = tokens.get(bare(jid));
        if (token == null || !token.hasToken() || isExpired(token.timestamp(), now)) {
            return Optional.empty();
        }
        return Optional.of(token);
    }

    public boolean shouldIssuePrivacyToken(String jid) {
        return shouldIssuePrivacyToken(jid, System.currentTimeMillis() / 1000L);
    }

    public boolean shouldIssuePrivacyToken(String jid, long now) {
        String key = tokenStorageJid(jid);
        if (key == null || !isRegularUser(key)) return false;
        PrivacyToken token = tokens.get(key);
        if (token == null || token.senderTimestamp() <= 0) return true;
        return bucket(now) > bucket(token.senderTimestamp());
    }

    public synchronized int pruneExpiredPrivacyTokens() {
        return pruneExpiredPrivacyTokens(System.currentTimeMillis() / 1000L);
    }

    public synchronized int pruneExpiredPrivacyTokens(long now) {
        int removed = 0;
        for (PrivacyToken token : List.copyOf(tokens.values())) {
            boolean receivedStale = !token.hasToken() || isExpired(token.timestamp(), now);
            boolean senderStale = token.senderTimestamp() <= 0
                || isExpired(token.senderTimestamp(), now);
            if (!receivedStale || !senderStale) continue;
            try {
                store.deletePrivacyToken(token.jid());
                tokens.remove(token.jid());
                removed++;
            } catch (IOException e) {
                LOG.warn("Failed to prune privacy token for {}", token.jid(), e);
            }
        }
        return removed;
    }

    public static boolean isExpired(long timestamp, long now) {
        if (timestamp <= 0) return true;
        long cutoff = (bucket(now) - (TC_TOKEN_NUM_BUCKETS - 1)) * TC_TOKEN_BUCKET_SECONDS;
        return timestamp < cutoff;
    }

    private static long bucket(long timestamp) {
        return Math.floorDiv(timestamp, TC_TOKEN_BUCKET_SECONDS);
    }

    public static boolean validPair(String lid, String pn) {
        return isLid(lid) && isPn(pn);
    }

    public static boolean isLid(String jid) {
        Jid parsed = parse(jid);
        return parsed != null && numeric(parsed.user())
            && (Jid.SERVER_LID.equals(parsed.server())
                || Jid.SERVER_HOSTED_LID.equals(parsed.server()));
    }

    public static boolean isPn(String jid) {
        Jid parsed = parse(jid);
        return parsed != null && numeric(parsed.user())
            && (Jid.SERVER_WHATSAPP.equals(parsed.server())
                || Jid.SERVER_HOSTED.equals(parsed.server())
                || Jid.SERVER_CUS.equals(parsed.server()));
    }

    public static boolean validUserJid(String jid) {
        return isLid(jid) || isPn(jid);
    }

    public static boolean isRegularUser(String jid) {
        Jid parsed = parse(jid);
        return validUserJid(jid) && !"0".equals(parsed.user());
    }

    public static String bare(String jid) {
        Jid parsed = parse(jid);
        if (parsed == null) return null;
        String server = Jid.SERVER_CUS.equals(parsed.server())
            ? Jid.SERVER_WHATSAPP : parsed.server();
        return parsed.user() + "@" + server;
    }

    private static Jid parse(String jid) {
        if (jid == null || jid.isBlank()) return null;
        try {
            Jid parsed = Jid.parse(jid.trim());
            return parsed == null || parsed.user().isBlank() || parsed.server().isBlank()
                ? null : parsed;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean numeric(String value) {
        return value != null && !value.isEmpty() && value.chars().allMatch(Character::isDigit);
    }
}
