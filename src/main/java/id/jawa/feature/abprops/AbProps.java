package id.jawa.feature.abprops;

import id.jawa.domain.model.Jid;
import id.jawa.protocol.codec.BinaryNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class AbProps {

    public static final int PRIVACY_TOKEN_ON_1TO1 = 10518;
    public static final int PROFILE_PIC_PRIVACY_TOKEN = 9666;
    public static final int LID_TRUSTED_TOKEN_ISSUE_TO_LID = 14303;

    private AbProps() {}

    public record Prop(int code, String value, Integer expoKey,
                       Integer eventCode, Integer samplingWeight) {}

    public record Snapshot(String abKey, String hash, Long refresh,
                           String refreshId, boolean delta,
                           Map<Integer, Prop> props) {
        public Snapshot {
            props = props == null ? Map.of() : Map.copyOf(props);
        }

        public String value(int code) {
            Prop prop = props.get(code);
            return prop == null ? null : prop.value();
        }

        public boolean bool(int code, boolean fallback) {
            return parseBool(value(code), fallback);
        }

        public int integer(int code, int fallback) {
            String value = value(code);
            if (value == null) return fallback;
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        public long longValue(int code, long fallback) {
            String value = value(code);
            if (value == null) return fallback;
            try {
                return Long.parseLong(value.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        public double decimal(int code, double fallback) {
            String value = value(code);
            if (value == null) return fallback;
            try {
                return Double.parseDouble(value.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    public static BinaryNode buildQuery(String iqId, String hash, String refreshId) {
        Map<String, String> propsAttrs = new LinkedHashMap<>();
        propsAttrs.put("protocol", "1");
        if (hash != null && !hash.isBlank()) propsAttrs.put("hash", hash);
        if (refreshId != null && !refreshId.isBlank()) {
            propsAttrs.put("refresh_id", refreshId);
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", Jid.SERVER_WHATSAPP);
        attrs.put("type", "get");
        attrs.put("xmlns", "abt");
        if (iqId != null && !iqId.isBlank()) attrs.put("id", iqId);
        return new BinaryNode("iq", attrs,
            List.of(new BinaryNode("props", propsAttrs, null)));
    }

    public static Snapshot parseResponse(BinaryNode iqResult) {
        if (iqResult == null) return null;
        BinaryNode props = iqResult.child("props");
        if (props == null) return null;
        Map<Integer, Prop> parsed = new LinkedHashMap<>();
        for (BinaryNode node : props.children("prop")) {
            Integer code = parseInt(node.attr("config_code"));
            Integer eventCode = parseInt(node.attr("event_code"));
            Integer samplingWeight = parseInt(node.attr("sampling_weight"));
            Integer expoKey = parseInt(node.attr("config_expo_key"));
            String value = node.attr("config_value");
            if (code == null && eventCode == null) continue;
            int key = code == null ? -eventCode : code;
            parsed.put(key, new Prop(key, value, expoKey, eventCode, samplingWeight));
        }
        return new Snapshot(
            props.attr("ab_key"),
            props.attr("hash"),
            parseLong(props.attr("refresh")),
            props.attr("refresh_id"),
            "true".equals(props.attr("delta")) || "1".equals(props.attr("delta")),
            parsed);
    }

    public static boolean parseBool(String value, boolean fallback) {
        if (value == null) return fallback;
        String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.equals("true") || normalized.equals("1")) return true;
        if (normalized.equals("false") || normalized.equals("0")) return false;
        return fallback;
    }

    private static Integer parseInt(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static final class Cache {
        private final Map<Integer, Prop> props = new ConcurrentHashMap<>();
        private volatile String abKey;
        private volatile String hash;
        private volatile Long refresh;
        private volatile String refreshId;
        private volatile boolean seeded;

        public synchronized Snapshot apply(Snapshot snapshot) {
            if (snapshot == null) return snapshot();
            if (!snapshot.delta() || !seeded) {
                props.clear();
            }
            props.putAll(snapshot.props());
            if (snapshot.abKey() != null) abKey = snapshot.abKey();
            if (snapshot.hash() != null) hash = snapshot.hash();
            if (snapshot.refresh() != null) refresh = snapshot.refresh();
            if (snapshot.refreshId() != null) refreshId = snapshot.refreshId();
            seeded = true;
            return snapshot();
        }

        public Snapshot snapshot() {
            return new Snapshot(abKey, hash, refresh, refreshId, false,
                new LinkedHashMap<>(props));
        }

        public String hash() { return hash; }

        public String refreshId() { return refreshId; }

        public boolean seeded() { return seeded; }

        public String value(int code) {
            Prop prop = props.get(code);
            return prop == null ? null : prop.value();
        }

        public boolean bool(int code, boolean fallback) {
            return parseBool(value(code), fallback);
        }

        public int integer(int code, int fallback) {
            return snapshot().integer(code, fallback);
        }
    }
}
