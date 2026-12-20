package id.jawa.domain.store;

import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;

import java.io.IOException;
import java.util.List;

/**
 * Persistence for LID mappings and trusted-contact privacy tokens.
 */
public interface IdentityStore {
    List<LidMapping> loadLidMappings() throws IOException;
    void saveLidMapping(LidMapping mapping) throws IOException;
    void deleteLidMapping(String lid) throws IOException;

    List<PrivacyToken> loadPrivacyTokens() throws IOException;
    void savePrivacyToken(PrivacyToken token) throws IOException;
    void deletePrivacyToken(String jid) throws IOException;
}
