package id.jawa.domain.store;

import id.jawa.protocol.crypto.KeyPair25519;

import java.io.IOException;
import java.util.Map;

public interface PersistentStore extends AuthStore, IdentityStore, MessageSecretStore {

    Map<String, byte[]> loadSessions() throws IOException;

    void saveSession(String address, byte[] record);

    void deleteSession(String address);

    Map<Integer, KeyPair25519> loadPreKeys() throws IOException;

    void savePreKey(int id, KeyPair25519 keyPair);

    void deletePreKey(int id);

    void prunePreKeys(int keepCount);

    Map<String, byte[]> loadSenderKeys() throws IOException;

    void saveSenderKey(String name, byte[] record);

    void deleteSenderKey(String name);

    Map<String, byte[]> loadAppStateKeys() throws IOException;

    void saveAppStateKey(String id, byte[] keyData);

    void deleteAppStateKey(String id);

    String[] loadAppStateCollectionRaw(String name) throws IOException;

    void saveAppStateCollectionRaw(String name, long version, byte[] hash, String mutations);

    String getAppStateMeta(String key);

    void putAppStateMeta(String key, String value);
}
