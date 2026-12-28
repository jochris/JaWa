package id.jawa.domain.store;

import org.whispersystems.libsignal.groups.SenderKeyName;
import org.whispersystems.libsignal.groups.state.SenderKeyRecord;
import org.whispersystems.libsignal.groups.state.SenderKeyStore;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory implementation of {@link SenderKeyStore} with optional persistent file storage backing.
 * <p>
 * Manages Signal group session keys in memory with thread-safe concurrent access,
 * and persists records when backed by a {@link FileSenderKeyStorage} instance.
 */
public final class InMemorySenderKeyStore implements SenderKeyStore {

    private final ConcurrentMap<SenderKeyName, byte[]> records = new ConcurrentHashMap<>();
    private final FileSenderKeyStorage storage;
    private final ConcurrentMap<SenderKeyName, String> participantDigests =
        new ConcurrentHashMap<>();

    public InMemorySenderKeyStore() {
        this(null);
    }

    public InMemorySenderKeyStore(FileSenderKeyStorage storage) {
        this.storage = storage;
    }

    @Override
    public void storeSenderKey(SenderKeyName senderKeyName, SenderKeyRecord record) {
        byte[] serialized = record.serialize();
        records.put(senderKeyName, serialized);
        if (storage != null) storage.put(senderKeyName, serialized);
    }

    @Override
    public SenderKeyRecord loadSenderKey(SenderKeyName senderKeyName) {
        byte[] serialized = records.get(senderKeyName);
        if (serialized == null && storage != null) serialized = storage.get(senderKeyName);
        if (serialized == null) return new SenderKeyRecord();
        try {
            return new SenderKeyRecord(serialized);
        } catch (IOException e) {
            throw new IllegalStateException("corrupt sender-key record for " + senderKeyName, e);
        }
    }

    public String participantDigest(SenderKeyName name) {
        return participantDigests.get(name);
    }

    public void participantDigest(SenderKeyName name, String digest) {
        participantDigests.put(name, digest);
    }

    public void delete(SenderKeyName name) {
        records.remove(name);
        participantDigests.remove(name);
        if (storage != null) storage.delete(name);
    }

    public boolean isEmpty(SenderKeyName name) {
        byte[] s = records.get(name);
        if ((s == null || s.length == 0) && storage != null) s = storage.get(name);
        return s == null || s.length == 0;
    }
}
