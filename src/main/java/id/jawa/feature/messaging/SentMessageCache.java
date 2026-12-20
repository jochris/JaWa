package id.jawa.feature.messaging;

import id.jawa.proto.Wa;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Bounded in-memory cache of recently sent messages, used to answer retry
 * receipts without asking the application. WhatsApp Web and whatsmeow keep
 * the last 256 sent messages for this purpose; JaWa mirrors that default.
 * <p>
 * Lookup is tolerant of chat identity form: an exact chat+id match wins,
 * otherwise a unique id match is returned (retry receipts may name the chat
 * in PN form while the message was sent to the LID form, or vice versa).
 */
public final class SentMessageCache {

    public static final int DEFAULT_CAPACITY = 256;

    /** One cached outbound message. */
    public record Entry(String chatJid, String msgId, Wa.Message message,
                        long timestampSeconds) {}

    private final int capacity;
    private final LinkedHashMap<String, Entry> entries;

    public SentMessageCache() {
        this(DEFAULT_CAPACITY);
    }

    public SentMessageCache(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        this.capacity = capacity;
        this.entries = new LinkedHashMap<>(capacity * 2, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > SentMessageCache.this.capacity;
            }
        };
    }

    private static String key(String chatJid, String msgId) {
        return chatJid + '\n' + msgId;
    }

    public synchronized void put(String chatJid, String msgId, Wa.Message message) {
        put(chatJid, msgId, message, System.currentTimeMillis() / 1000L);
    }

    public synchronized void put(String chatJid, String msgId, Wa.Message message,
                                 long timestampSeconds) {
        if (chatJid == null || msgId == null || message == null) return;
        entries.put(key(chatJid, msgId),
            new Entry(chatJid, msgId, message, timestampSeconds));
    }

    public synchronized Optional<Entry> get(String chatJid, String msgId) {
        if (msgId == null) return Optional.empty();
        if (chatJid != null) {
            Entry exact = entries.get(key(chatJid, msgId));
            if (exact != null) return Optional.of(exact);
        }
        Entry found = null;
        for (Entry entry : entries.values()) {
            if (!msgId.equals(entry.msgId())) continue;
            if (found != null) return Optional.empty();
            found = entry;
        }
        return Optional.ofNullable(found);
    }

    public synchronized boolean remove(String chatJid, String msgId) {
        if (chatJid == null || msgId == null) return false;
        return entries.remove(key(chatJid, msgId)) != null;
    }

    public synchronized int size() {
        return entries.size();
    }

    public int capacity() {
        return capacity;
    }

    public synchronized void clear() {
        entries.clear();
    }

    @Override
    public synchronized String toString() {
        return "SentMessageCache[size=" + entries.size() + ", capacity=" + capacity + "]";
    }

}
