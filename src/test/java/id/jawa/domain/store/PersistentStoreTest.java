package id.jawa.domain.store;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.feature.appstate.AppStateCollectionState;
import id.jawa.feature.appstate.AppStateKey;
import id.jawa.feature.appstate.AppStateStateStore;
import id.jawa.feature.appstate.FileAppStateKeyStorage;
import id.jawa.feature.appstate.PatchName;
import id.jawa.protocol.crypto.KeyPair25519;
import org.junit.jupiter.api.Test;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.groups.SenderKeyName;
import org.whispersystems.libsignal.state.SessionRecord;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class PersistentStoreTest {

    @Test
    public void customStoreBacksEveryStorage() throws Exception {
        CustomStore store = new CustomStore();
        SignalProtocolAddress address = new SignalProtocolAddress("628123456789", 0);

        new FileSessionStorage(store).put(address, new SessionRecord());
        assertThat(new FileSessionStorage(store).contains(address)).isTrue();

        new FilePreKeyStorage(store).put(7, new KeyPair25519(new byte[32], new byte[32]));
        assertThat(new FilePreKeyStorage(store).get(7)).isNotNull();

        SenderKeyName senderKey = new SenderKeyName("123@g.us", address);
        new FileSenderKeyStorage(store).put(senderKey, new byte[]{1, 2, 3});
        assertThat(new FileSenderKeyStorage(store).get(senderKey))
            .containsExactly((byte) 1, (byte) 2, (byte) 3);

        byte[] appKeyId = new byte[]{4, 5, 6};
        new FileAppStateKeyStorage(store).put(new AppStateKey(appKeyId, new byte[32]));
        assertThat(new FileAppStateKeyStorage(store).get(appKeyId)).isNotNull();

        AppStateCollectionState state = new AppStateCollectionState(
            3, new byte[128], Map.of("index", "value"));
        new AppStateStateStore(store).save(PatchName.REGULAR, state);
        AppStateCollectionState loaded = new AppStateStateStore(store).load(PatchName.REGULAR);
        assertThat(loaded.version()).isEqualTo(3);
        assertThat(loaded.mutations()).containsEntry("index", "value");

        store.saveLidMapping(new LidMapping(
            "123@lid", "628123456789@s.whatsapp.net", LidMapping.Source.USYNC, 1));
        assertThat(store.loadLidMappings()).hasSize(1);

        store.saveMessageSecret(new MessageSecretRecord(
            "628123456789@s.whatsapp.net", "628123456789@s.whatsapp.net",
            "MSG1", new byte[32], 1, null, List.of(), 0));
        assertThat(store.loadMessageSecrets()).hasSize(1);
    }

    private static final class CustomStore implements PersistentStore {
        private AuthCreds creds;
        private final Map<String, byte[]> sessions = new HashMap<>();
        private final Map<Integer, KeyPair25519> preKeys = new HashMap<>();
        private final Map<String, byte[]> senderKeys = new HashMap<>();
        private final Map<String, byte[]> appStateKeys = new HashMap<>();
        private final Map<String, String[]> collections = new HashMap<>();
        private final Map<String, String> meta = new HashMap<>();
        private final List<LidMapping> lidMappings = new ArrayList<>();
        private final List<PrivacyToken> privacyTokens = new ArrayList<>();
        private final List<MessageSecretRecord> secrets = new ArrayList<>();

        public AuthCreds load() { return creds; }
        public void save(AuthCreds creds) { this.creds = creds; }
        public boolean isPaired() { return creds != null && creds.account != null; }
        public Map<String, byte[]> loadSessions() { return new HashMap<>(sessions); }
        public void saveSession(String address, byte[] record) { sessions.put(address, record); }
        public void deleteSession(String address) { sessions.remove(address); }
        public Map<Integer, KeyPair25519> loadPreKeys() { return new HashMap<>(preKeys); }
        public void savePreKey(int id, KeyPair25519 keyPair) { preKeys.put(id, keyPair); }
        public void deletePreKey(int id) { preKeys.remove(id); }
        public void prunePreKeys(int keepCount) {
            preKeys.keySet().stream().sorted().limit(
                Math.max(0, preKeys.size() - keepCount)).toList().forEach(preKeys::remove);
        }
        public Map<String, byte[]> loadSenderKeys() { return new HashMap<>(senderKeys); }
        public void saveSenderKey(String name, byte[] record) { senderKeys.put(name, record); }
        public void deleteSenderKey(String name) { senderKeys.remove(name); }
        public Map<String, byte[]> loadAppStateKeys() { return new HashMap<>(appStateKeys); }
        public void saveAppStateKey(String id, byte[] keyData) { appStateKeys.put(id, keyData); }
        public void deleteAppStateKey(String id) { appStateKeys.remove(id); }
        public String[] loadAppStateCollectionRaw(String name) { return collections.get(name); }
        public void saveAppStateCollectionRaw(
                String name, long version, byte[] hash, String mutations) {
            collections.put(name, new String[]{
                Long.toString(version), AppStateCollectionState.b64(hash), mutations});
        }
        public String getAppStateMeta(String key) { return meta.get(key); }
        public void putAppStateMeta(String key, String value) { meta.put(key, value); }
        public List<LidMapping> loadLidMappings() { return List.copyOf(lidMappings); }
        public void saveLidMapping(LidMapping mapping) { lidMappings.add(mapping); }
        public void deleteLidMapping(String lid) {
            lidMappings.removeIf(mapping -> mapping.lid().equals(lid));
        }
        public List<PrivacyToken> loadPrivacyTokens() { return List.copyOf(privacyTokens); }
        public void savePrivacyToken(PrivacyToken token) { privacyTokens.add(token); }
        public void deletePrivacyToken(String jid) {
            privacyTokens.removeIf(token -> token.jid().equals(jid));
        }
        public List<MessageSecretRecord> loadMessageSecrets() { return List.copyOf(secrets); }
        public void saveMessageSecret(MessageSecretRecord record) { secrets.add(record); }
        public void deleteMessageSecret(String chatJid, String senderJid, String messageId) {
            secrets.removeIf(record -> record.messageId().equals(messageId));
        }
    }
}
