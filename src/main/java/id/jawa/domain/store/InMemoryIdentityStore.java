package id.jawa.domain.store;

import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Non-persistent identity store used for custom auth stores without identity support. */
public final class InMemoryIdentityStore implements IdentityStore {
    private final ConcurrentHashMap<String, LidMapping> mappings = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PrivacyToken> tokens = new ConcurrentHashMap<>();

    @Override public List<LidMapping> loadLidMappings() { return List.copyOf(mappings.values()); }
    @Override public void saveLidMapping(LidMapping mapping) { mappings.put(mapping.lid(), mapping); }
    @Override public void deleteLidMapping(String lid) { mappings.remove(lid); }
    @Override public List<PrivacyToken> loadPrivacyTokens() { return List.copyOf(tokens.values()); }
    @Override public void savePrivacyToken(PrivacyToken token) { tokens.put(token.jid(), token); }
    @Override public void deletePrivacyToken(String jid) { tokens.remove(jid); }
}
