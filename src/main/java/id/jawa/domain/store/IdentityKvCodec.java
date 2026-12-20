package id.jawa.domain.store;

import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.protocol.crypto.Bytes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Key-value encoding shared by file-backed identity stores. */
final class IdentityKvCodec {
    private IdentityKvCodec() {}

    static List<LidMapping> mappings(Map<String, String> kv) {
        List<LidMapping> out = new ArrayList<>();
        kv.forEach((key, value) -> {
            if (!key.startsWith("lid.")) return;
            String[] parts = value.split("\\|", -1);
            if (parts.length != 3) return;
            try {
                out.add(new LidMapping(key.substring(4), parts[0],
                    LidMapping.Source.valueOf(parts[1]), Long.parseLong(parts[2])));
            } catch (RuntimeException ignored) {}
        });
        return out;
    }

    static void putMapping(Map<String, String> kv, LidMapping mapping) {
        kv.put("lid." + mapping.lid(),
            mapping.pn() + "|" + mapping.source().name() + "|" + mapping.updatedAt());
    }

    static List<PrivacyToken> tokens(Map<String, String> kv) {
        List<PrivacyToken> out = new ArrayList<>();
        kv.forEach((key, value) -> {
            if (!key.startsWith("tctoken.")) return;
            String[] parts = value.split("\\|", -1);
            if (parts.length != 3) return;
            try {
                byte[] token = parts[0].isEmpty() ? new byte[0] : Bytes.fromBase64(parts[0]);
                out.add(new PrivacyToken(key.substring(8), token,
                    Long.parseLong(parts[1]), Long.parseLong(parts[2])));
            } catch (RuntimeException ignored) {}
        });
        return out;
    }

    static void putToken(Map<String, String> kv, PrivacyToken token) {
        String encoded = token.hasToken() ? Bytes.toBase64(token.token()) : "";
        kv.put("tctoken." + token.jid(),
            encoded + "|" + token.timestamp() + "|" + token.senderTimestamp());
    }

    static boolean isIdentityKey(String key) {
        return key.startsWith("lid.") || key.startsWith("tctoken.");
    }
}
