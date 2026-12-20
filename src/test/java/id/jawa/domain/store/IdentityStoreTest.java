package id.jawa.domain.store;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.model.SignedPreKey;
import id.jawa.protocol.crypto.KeyPair25519;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityStoreTest {
    @Test
    void fileAuthStorePreservesIdentityAcrossCredentialSaves(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("session.kv");
        FileAuthStore store = new FileAuthStore(file);
        store.saveLidMapping(new LidMapping("123@lid", "628111@s.whatsapp.net",
            LidMapping.Source.USYNC, 100));
        store.savePrivacyToken(new PrivacyToken("123@lid", new byte[]{1, 2}, 100, 90));

        AuthCreds creds = new AuthCreds();
        var kp = new KeyPair25519(new byte[32], new byte[32]);
        creds.noiseKey = kp;
        creds.signedIdentityKey = kp;
        creds.signedPreKey = new SignedPreKey(1, kp, new byte[64]);
        creds.registrationId = 7;
        creds.advSecretKey = new byte[32];
        store.save(creds);

        FileAuthStore reloaded = new FileAuthStore(file);
        assertThat(reloaded.loadLidMappings()).hasSize(1);
        assertThat(reloaded.loadPrivacyTokens()).hasSize(1);
        assertThat(reloaded.loadPrivacyTokens().get(0).token())
            .containsExactly((byte) 1, (byte) 2);
    }

    @Test
    void sqliteIdentityTablesPersist(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("identity.db");
        try (SqliteAuthStore store = new SqliteAuthStore(db)) {
            store.saveLidMapping(new LidMapping("123@lid", "628111@s.whatsapp.net",
                LidMapping.Source.BLOCKLIST, 100));
            store.savePrivacyToken(new PrivacyToken("123@lid", new byte[0], 100, 100));
            assertThat(store.getStats()).containsEntry("lid_mappings", 1)
                .containsEntry("privacy_tokens", 1);
        }
        try (SqliteAuthStore store = new SqliteAuthStore(db)) {
            assertThat(store.loadLidMappings()).hasSize(1);
            assertThat(store.loadPrivacyTokens()).hasSize(1);
            store.clearAll();
            assertThat(store.loadLidMappings()).isEmpty();
            assertThat(store.loadPrivacyTokens()).isEmpty();
        }
    }
}
