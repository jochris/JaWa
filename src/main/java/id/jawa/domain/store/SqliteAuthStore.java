package id.jawa.domain.store;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.model.SignedPreKey;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.KeyPair25519;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SQLite-based implementation of {@link AuthStore} providing single-file transactional storage
 * for credentials, sessions, pre-keys, sender keys, and app-state synchronization keys.
 */
public final class SqliteAuthStore implements AuthStore, IdentityStore, MessageSecretStore, AutoCloseable {

    private final String jdbcUrl;

    /**
     * Initializes a new SQLite auth store located at the specified database file path.
     *
     * @param dbFile path to the SQLite database file
     */
    public SqliteAuthStore(Path dbFile) {
        if (dbFile.getParent() != null) {
            try {
                Files.createDirectories(dbFile.getParent());
            } catch (IOException e) {
                throw new IllegalStateException("Failed to create directory for SQLite DB: " + dbFile, e);
            }
        }
        this.jdbcUrl = "jdbc:sqlite:" + dbFile.toAbsolutePath();
        initDb();
    }

    /**
     * Initializes a new SQLite auth store with a string path.
     *
     * @param dbPath filesystem path to the SQLite database file
     */
    public SqliteAuthStore(String dbPath) {
        this(Path.of(dbPath));
    }

    private Connection getConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl);
    }

    private void initDb() {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS credentials (
                    key TEXT PRIMARY KEY,
                    value TEXT
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS sessions (
                    address TEXT PRIMARY KEY,
                    record BLOB
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS prekeys (
                    id INTEGER PRIMARY KEY,
                    priv_key BLOB,
                    pub_key BLOB
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS sender_keys (
                    name TEXT PRIMARY KEY,
                    record BLOB
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS appstate_keys (
                    id TEXT PRIMARY KEY,
                    key_data BLOB
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS lid_mappings (
                    lid TEXT PRIMARY KEY,
                    pn TEXT NOT NULL,
                    source TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS message_secrets (
                    chat_jid TEXT NOT NULL,
                    sender_jid TEXT NOT NULL,
                    message_id TEXT NOT NULL,
                    secret BLOB NOT NULL,
                    timestamp INTEGER NOT NULL,
                    poll_name TEXT,
                    poll_options TEXT,
                    selectable_options_count INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (chat_jid, sender_jid, message_id)
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS appstate_collections (
                    name TEXT PRIMARY KEY,
                    version INTEGER NOT NULL,
                    hash BLOB NOT NULL,
                    mutations TEXT NOT NULL
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS appstate_meta (
                    key TEXT PRIMARY KEY,
                    value TEXT
                );
            """);
            stmt.executeUpdate("""
                CREATE TABLE IF NOT EXISTS privacy_tokens (
                    jid TEXT PRIMARY KEY,
                    token BLOB NOT NULL,
                    timestamp INTEGER NOT NULL,
                    sender_timestamp INTEGER NOT NULL
                );
            """);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize SQLite database tables: " + jdbcUrl, e);
        }
    }

    @Override
    public synchronized AuthCreds load() throws IOException {
        Map<String, String> kv = readKv();
        if (kv.isEmpty() || kv.get("noiseKey.priv") == null) {
            return null;
        }

        AuthCreds c = new AuthCreds();
        c.noiseKey = new KeyPair25519(b64(kv.get("noiseKey.priv")), b64(kv.get("noiseKey.pub")));
        c.signedIdentityKey = new KeyPair25519(
            b64(kv.get("identityKey.priv")), b64(kv.get("identityKey.pub")));
        c.signedPreKey = new SignedPreKey(
            Integer.parseInt(kv.get("signedPreKey.id")),
            new KeyPair25519(b64(kv.get("signedPreKey.priv")), b64(kv.get("signedPreKey.pub"))),
            b64(kv.get("signedPreKey.sig")));
        c.registrationId   = Integer.parseInt(kv.get("registrationId"));
        c.advSecretKey     = b64(kv.get("advSecretKey"));
        c.nextPreKeyId     = parseIntOrDefault(kv.get("nextPreKeyId"), 1);
        c.firstUnuploadedPreKeyId = parseIntOrDefault(kv.get("firstUnuploadedPreKeyId"), 1);
        c.accountSyncCounter      = parseIntOrDefault(kv.get("accountSyncCounter"), 0);
        c.account  = b64Opt(kv.get("account"));
        c.meJid    = kv.get("meJid");
        c.meLid    = kv.get("meLid");
        c.pushName = kv.get("pushName");
        c.platform = kv.get("platform");
        return c;
    }

    @Override
    public synchronized void save(AuthCreds c) throws IOException {
        Map<String, String> kv = new LinkedHashMap<>();
        kv.put("noiseKey.priv",     Bytes.toBase64(c.noiseKey.privateKey()));
        kv.put("noiseKey.pub",      Bytes.toBase64(c.noiseKey.publicKey()));
        kv.put("identityKey.priv",  Bytes.toBase64(c.signedIdentityKey.privateKey()));
        kv.put("identityKey.pub",   Bytes.toBase64(c.signedIdentityKey.publicKey()));
        kv.put("signedPreKey.id",   Integer.toString(c.signedPreKey.keyId()));
        kv.put("signedPreKey.priv", Bytes.toBase64(c.signedPreKey.keyPair().privateKey()));
        kv.put("signedPreKey.pub",  Bytes.toBase64(c.signedPreKey.keyPair().publicKey()));
        kv.put("signedPreKey.sig",  Bytes.toBase64(c.signedPreKey.signature()));
        kv.put("registrationId",    Integer.toString(c.registrationId));
        kv.put("advSecretKey",      Bytes.toBase64(c.advSecretKey));
        kv.put("nextPreKeyId",      Integer.toString(c.nextPreKeyId));
        kv.put("firstUnuploadedPreKeyId", Integer.toString(c.firstUnuploadedPreKeyId));
        kv.put("accountSyncCounter", Integer.toString(c.accountSyncCounter));
        if (c.account  != null) kv.put("account",  Bytes.toBase64(c.account));
        if (c.meJid    != null) kv.put("meJid",    c.meJid);
        if (c.meLid    != null) kv.put("meLid",    c.meLid);
        if (c.pushName != null) kv.put("pushName", c.pushName);
        if (c.platform != null) kv.put("platform", c.platform);
        writeKv(kv);
    }

    @Override
    public boolean isPaired() throws IOException {
        AuthCreds c = load();
        return c != null && c.account != null && c.meJid != null;
    }

    public synchronized Map<String, byte[]> loadSessions() throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT address, record FROM sessions")) {
            while (rs.next()) {
                out.put(rs.getString("address"), rs.getBytes("record"));
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read sessions from SQLite: " + jdbcUrl, e);
        }
        return out;
    }

    public synchronized void saveSession(String address, byte[] record) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO sessions (address, record) VALUES (?, ?) ON CONFLICT(address) DO UPDATE SET record = excluded.record")) {
            pstmt.setString(1, address);
            pstmt.setBytes(2, record);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save session for " + address + " to SQLite", e);
        }
    }

    public synchronized void deleteSession(String address) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement("DELETE FROM sessions WHERE address = ?")) {
            pstmt.setString(1, address);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to delete session for " + address + " from SQLite", e);
        }
    }

    public synchronized Map<Integer, KeyPair25519> loadPreKeys() throws IOException {
        Map<Integer, KeyPair25519> out = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id, priv_key, pub_key FROM prekeys")) {
            while (rs.next()) {
                int id = rs.getInt("id");
                byte[] priv = rs.getBytes("priv_key");
                byte[] pub = rs.getBytes("pub_key");
                if (priv != null && pub != null && priv.length == 32 && pub.length == 32) {
                    out.put(id, new KeyPair25519(priv, pub));
                }
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read prekeys from SQLite: " + jdbcUrl, e);
        }
        return out;
    }

    public synchronized void savePreKey(int id, KeyPair25519 kp) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO prekeys (id, priv_key, pub_key) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET priv_key = excluded.priv_key, pub_key = excluded.pub_key")) {
            pstmt.setInt(1, id);
            pstmt.setBytes(2, kp.privateKey());
            pstmt.setBytes(3, kp.publicKey());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save prekey " + id + " to SQLite", e);
        }
    }

    public synchronized void deletePreKey(int id) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement("DELETE FROM prekeys WHERE id = ?")) {
            pstmt.setInt(1, id);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to delete prekey " + id + " from SQLite", e);
        }
    }

    public synchronized void prunePreKeys(int keepCount) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "DELETE FROM prekeys WHERE id NOT IN (SELECT id FROM prekeys ORDER BY id DESC LIMIT ?)")) {
            pstmt.setInt(1, keepCount);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to prune prekeys in SQLite", e);
        }
    }

    public synchronized Map<String, byte[]> loadSenderKeys() throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT name, record FROM sender_keys")) {
            while (rs.next()) {
                out.put(rs.getString("name"), rs.getBytes("record"));
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read sender keys from SQLite: " + jdbcUrl, e);
        }
        return out;
    }

    public synchronized void saveSenderKey(String name, byte[] record) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO sender_keys (name, record) VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET record = excluded.record")) {
            pstmt.setString(1, name);
            pstmt.setBytes(2, record);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save sender key " + name + " to SQLite", e);
        }
    }

    public synchronized void deleteSenderKey(String name) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement("DELETE FROM sender_keys WHERE name = ?")) {
            pstmt.setString(1, name);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to delete sender key " + name + " from SQLite", e);
        }
    }

    public synchronized Map<String, byte[]> loadAppStateKeys() throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id, key_data FROM appstate_keys")) {
            while (rs.next()) {
                out.put(rs.getString("id"), rs.getBytes("key_data"));
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read app-state keys from SQLite: " + jdbcUrl, e);
        }
        return out;
    }

    public synchronized void saveAppStateKey(String id, byte[] keyData) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO appstate_keys (id, key_data) VALUES (?, ?) ON CONFLICT(id) DO UPDATE SET key_data = excluded.key_data")) {
            pstmt.setString(1, id);
            pstmt.setBytes(2, keyData);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save app-state key " + id + " to SQLite", e);
        }
    }

    public synchronized void deleteAppStateKey(String id) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement("DELETE FROM appstate_keys WHERE id = ?")) {
            pstmt.setString(1, id);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to delete app-state key " + id + " from SQLite", e);
        }
    }


    /** Returns {version, hashBase64Url, mutationsText} or null when never synced. */
    public synchronized String[] loadAppStateCollectionRaw(String name) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "SELECT version, hash, mutations FROM appstate_collections WHERE name = ?")) {
            pstmt.setString(1, name);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (!rs.next()) return null;
                return new String[] {
                    Long.toString(rs.getLong("version")),
                    java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(rs.getBytes("hash")),
                    rs.getString("mutations")
                };
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read app-state collection from SQLite: " + jdbcUrl, e);
        }
    }

    public synchronized void saveAppStateCollectionRaw(String name, long version, byte[] hash, String mutations) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO appstate_collections (name, version, hash, mutations) VALUES (?, ?, ?, ?) "
                 + "ON CONFLICT(name) DO UPDATE SET version = excluded.version, hash = excluded.hash, "
                 + "mutations = excluded.mutations")) {
            pstmt.setString(1, name);
            pstmt.setLong(2, version);
            pstmt.setBytes(3, hash);
            pstmt.setString(4, mutations);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save app-state collection " + name + " to SQLite", e);
        }
    }

    public synchronized String getAppStateMeta(String key) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "SELECT value FROM appstate_meta WHERE key = ?")) {
            pstmt.setString(1, key);
            try (ResultSet rs = pstmt.executeQuery()) {
                return rs.next() ? rs.getString("value") : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to read app-state meta " + key + " from SQLite", e);
        }
    }

    public synchronized void putAppStateMeta(String key, String value) {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO appstate_meta (key, value) VALUES (?, ?) "
                 + "ON CONFLICT(key) DO UPDATE SET value = excluded.value")) {
            pstmt.setString(1, key);
            pstmt.setString(2, value);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to save app-state meta " + key + " to SQLite", e);
        }
    }

    @Override public synchronized List<LidMapping> loadLidMappings() throws IOException {
        List<LidMapping> out = new ArrayList<>();
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT lid, pn, source, updated_at FROM lid_mappings")) {
            while (rs.next()) {
                try {
                    out.add(new LidMapping(rs.getString(1), rs.getString(2),
                        LidMapping.Source.valueOf(rs.getString(3)), rs.getLong(4)));
                } catch (RuntimeException ignored) {}
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read LID mappings from SQLite", e);
        }
        return out;
    }

    @Override public synchronized void saveLidMapping(LidMapping mapping) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO lid_mappings (lid, pn, source, updated_at) VALUES (?, ?, ?, ?) "
                 + "ON CONFLICT(lid) DO UPDATE SET pn = excluded.pn, source = excluded.source, "
                 + "updated_at = excluded.updated_at")) {
            pstmt.setString(1, mapping.lid());
            pstmt.setString(2, mapping.pn());
            pstmt.setString(3, mapping.source().name());
            pstmt.setLong(4, mapping.updatedAt());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed to save LID mapping to SQLite", e);
        }
    }

    @Override public synchronized void deleteLidMapping(String lid) throws IOException {
        deleteIdentityRow("DELETE FROM lid_mappings WHERE lid = ?", lid);
    }

    @Override public synchronized List<PrivacyToken> loadPrivacyTokens() throws IOException {
        List<PrivacyToken> out = new ArrayList<>();
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                 "SELECT jid, token, timestamp, sender_timestamp FROM privacy_tokens")) {
            while (rs.next()) {
                out.add(new PrivacyToken(rs.getString(1), rs.getBytes(2),
                    rs.getLong(3), rs.getLong(4)));
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read privacy tokens from SQLite", e);
        }
        return out;
    }

    @Override public synchronized void savePrivacyToken(PrivacyToken token) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO privacy_tokens (jid, token, timestamp, sender_timestamp) "
                 + "VALUES (?, ?, ?, ?) ON CONFLICT(jid) DO UPDATE SET token = excluded.token, "
                 + "timestamp = excluded.timestamp, sender_timestamp = excluded.sender_timestamp")) {
            pstmt.setString(1, token.jid());
            pstmt.setBytes(2, token.token());
            pstmt.setLong(3, token.timestamp());
            pstmt.setLong(4, token.senderTimestamp());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed to save privacy token to SQLite", e);
        }
    }

    @Override public synchronized void deletePrivacyToken(String jid) throws IOException {
        deleteIdentityRow("DELETE FROM privacy_tokens WHERE jid = ?", jid);
    }

    @Override public synchronized List<MessageSecretRecord> loadMessageSecrets()
            throws IOException {
        List<MessageSecretRecord> out = new ArrayList<>();
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                 "SELECT chat_jid, sender_jid, message_id, secret, timestamp, "
                 + "poll_name, poll_options, selectable_options_count "
                 + "FROM message_secrets")) {
            while (rs.next()) {
                List<String> options = new ArrayList<>();
                String encoded = rs.getString(7);
                if (encoded != null && !encoded.isEmpty()) {
                    for (String option : encoded.split(",", -1)) {
                        options.add(new String(Bytes.fromBase64Url(option),
                            java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
                out.add(new MessageSecretRecord(rs.getString(1), rs.getString(2),
                    rs.getString(3), rs.getBytes(4), rs.getLong(5),
                    rs.getString(6), options, rs.getInt(8)));
            }
        } catch (SQLException | RuntimeException e) {
            throw new IOException("Failed to read message secrets from SQLite", e);
        }
        return out;
    }

    @Override public synchronized void saveMessageSecret(MessageSecretRecord record)
            throws IOException {
        List<String> options = new ArrayList<>();
        for (String option : record.pollOptions()) {
            options.add(Bytes.toBase64Url(
                option.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "INSERT INTO message_secrets (chat_jid, sender_jid, message_id, "
                 + "secret, timestamp, poll_name, poll_options, "
                 + "selectable_options_count) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                 + "ON CONFLICT(chat_jid, sender_jid, message_id) DO UPDATE SET "
                 + "secret = excluded.secret, timestamp = excluded.timestamp, "
                 + "poll_name = excluded.poll_name, "
                 + "poll_options = excluded.poll_options, "
                 + "selectable_options_count = excluded.selectable_options_count")) {
            pstmt.setString(1, record.chatJid());
            pstmt.setString(2, record.senderJid());
            pstmt.setString(3, record.messageId());
            pstmt.setBytes(4, record.secret());
            pstmt.setLong(5, record.timestamp());
            pstmt.setString(6, record.pollName());
            pstmt.setString(7, String.join(",", options));
            pstmt.setInt(8, record.selectableOptionsCount());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed to save message secret to SQLite", e);
        }
    }

    @Override public synchronized void deleteMessageSecret(
            String chatJid, String senderJid, String messageId) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(
                 "DELETE FROM message_secrets WHERE chat_jid = ? "
                 + "AND sender_jid = ? AND message_id = ?")) {
            pstmt.setString(1, chatJid);
            pstmt.setString(2, senderJid);
            pstmt.setString(3, messageId);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed to delete message secret from SQLite", e);
        }
    }

    private void deleteIdentityRow(String sql, String key) throws IOException {
        try (Connection conn = getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, key);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed to delete identity row from SQLite", e);
        }
    }

    private Map<String, String> readKv() throws IOException {
        Map<String, String> kv = new LinkedHashMap<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT key, value FROM credentials")) {
            while (rs.next()) {
                kv.put(rs.getString("key"), rs.getString("value"));
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read credentials from SQLite: " + jdbcUrl, e);
        }
        return kv;
    }

    private void writeKv(Map<String, String> kv) throws IOException {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement pstmt = conn.prepareStatement(
                    "INSERT INTO credentials (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value")) {
                for (Map.Entry<String, String> e : kv.entrySet()) {
                    pstmt.setString(1, e.getKey());
                    pstmt.setString(2, e.getValue());
                    pstmt.addBatch();
                }
                pstmt.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw new IOException("Failed to save credentials to SQLite: " + jdbcUrl, e);
            }
        } catch (SQLException e) {
            throw new IOException("Failed to connect to SQLite: " + jdbcUrl, e);
        }
    }

    private static byte[] b64(String s)    { return s == null ? null : Bytes.fromBase64(s); }
    private static byte[] b64Opt(String s) { return s == null ? null : Bytes.fromBase64(s); }
    private static int parseIntOrDefault(String s, int d) {
        return s == null ? d : Integer.parseInt(s);
    }

    public synchronized void vacuum() {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("VACUUM");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to VACUUM SQLite database", e);
        }
    }

    public synchronized boolean checkIntegrity() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("PRAGMA integrity_check")) {
            return rs.next() && "ok".equalsIgnoreCase(rs.getString(1));
        } catch (SQLException e) {
            return false;
        }
    }

    public synchronized void clearAll() {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("DELETE FROM credentials");
            stmt.executeUpdate("DELETE FROM sessions");
            stmt.executeUpdate("DELETE FROM prekeys");
            stmt.executeUpdate("DELETE FROM sender_keys");
            stmt.executeUpdate("DELETE FROM appstate_keys");
            stmt.executeUpdate("DELETE FROM lid_mappings");
            stmt.executeUpdate("DELETE FROM privacy_tokens");
            stmt.executeUpdate("DELETE FROM message_secrets");
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to clear SQLite tables", e);
        }
    }

    public synchronized Map<String, Integer> getStats() {
        Map<String, Integer> stats = new LinkedHashMap<>();
        String[] tables = {"credentials", "sessions", "prekeys", "sender_keys", "appstate_keys", "lid_mappings", "privacy_tokens", "message_secrets"};
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            for (String table : tables) {
                try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    stats.put(table, rs.next() ? rs.getInt(1) : 0);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to fetch SQLite stats", e);
        }
        return stats;
    }

    @Override
    public void clear() {
        clearAll();
    }

    @Override
    public void close() {
    }
}
