package id.jawa.feature.username;

import id.jawa.domain.model.Jid;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Usernames {

    public record Info(String username, String state, String key) {}

    public record Availability(boolean available, List<String> suggestions) {}

    public record Resolved(String lid, String username, boolean keyRequired) {}

    public static final String QUERY_GET = "25347099718279209";
    public static final String QUERY_SET = "25757341163897635";
    public static final String QUERY_CHECK = "26122779627399568";
    public static final String QUERY_KEY_SET = "9749436995157074";

    private static final List<String> DOMAIN_SUFFIXES = List.of(
        ".com", ".org", ".net", ".int", ".edu", ".gov", ".mil", ".arpa",
        ".html", ".htm", ".txt", ".xml");
    private static final List<String> RESERVED_WORDS = List.of(
        "whatsapp", "instagram", "facebook", "oculus");

    private Usernames() {}

    public static String normalize(String username) {
        if (username == null) return null;
        String trimmed = username.trim();
        return trimmed.startsWith("@") ? trimmed.substring(1) : trimmed;
    }

    public static String validate(String username) {
        if (username == null || !username.matches("[a-zA-Z0-9_.]*")) {
            return "INVALID_CHARACTER";
        }
        if (username.length() < 3 || username.length() > 35) {
            return "INVALID_LENGTH";
        }
        if (!username.matches(".*[a-zA-Z].*")) return "INVALID_NO_LETTERS";
        if (username.startsWith(".") || username.endsWith(".")
                || username.contains("..")) {
            return "INVALID_PERIODS";
        }
        String lower = username.toLowerCase(Locale.ROOT);
        if (lower.startsWith("www.")) return "INVALID_WWW_PREFIX";
        for (String suffix : DOMAIN_SUFFIXES) {
            if (lower.endsWith(suffix)) return "INVALID_DOMAIN_SUFFIX";
        }
        for (String word : RESERVED_WORDS) {
            if (lower.contains(word)) return "INVALID_WORD";
        }
        return null;
    }

    public static String requireValid(String username) {
        String normalized = normalize(username);
        String error = validate(normalized);
        if (error != null) {
            throw new IllegalArgumentException("Invalid username: " + error);
        }
        return normalized;
    }

    public static boolean isValidKey(String key) {
        return key != null && key.matches("([0-9]{4}|[A-Z0-9]{6})");
    }

    public static String checkVars(String username, String sessionId) {
        return "{\"input\":" + NewsletterMex.jsonString(username)
            + ",\"session_id\":" + NewsletterMex.jsonString(sessionId)
            + ",\"source\":\"USER_INPUT\"}";
    }

    public static String setVars(String username, boolean reserved,
                                 String sessionId) {
        return "{\"input\":" + NewsletterMex.jsonString(username)
            + ",\"reserved\":" + reserved
            + ",\"session_id\":" + NewsletterMex.jsonString(sessionId)
            + ",\"source\":\"USER_INPUT\"}";
    }

    public static String keyVars(String key) {
        return key == null ? "{}"
            : "{\"pin\":" + NewsletterMex.jsonString(key) + "}";
    }

    public static Info parseInfo(String json) {
        Map<String, Object> payload = payload(json, "xwa2_username_get");
        Map<String, Object> info = payload == null ? null
            : NewsletterMex.map(payload.get("username_info"));
        if (info == null) return new Info(null, null, null);
        String username = NewsletterMex.str(info.get("username"));
        String state = NewsletterMex.str(info.get("state"));
        String key = NewsletterMex.str(info.get("pin"));
        return new Info(
            username == null || username.isBlank() ? null : normalize(username),
            "ACTIVE".equals(state) || "RESERVED".equals(state) ? state : null,
            key == null || key.isBlank() ? null : key);
    }

    public static Availability parseAvailability(String json) {
        Map<String, Object> payload = payload(json, "xwa2_username_check");
        if (payload == null) return new Availability(false, List.of());
        List<String> suggestions = new ArrayList<>();
        for (Object item : NewsletterMex.list(payload.get("suggestions"))) {
            String suggestion = NewsletterMex.str(item);
            if (suggestion != null && !suggestion.isBlank()) {
                suggestions.add(normalize(suggestion));
            }
        }
        return new Availability(
            "SUCCESS".equals(NewsletterMex.str(payload.get("result"))),
            List.copyOf(suggestions));
    }

    public static boolean parseSuccess(String json, String operation) {
        Map<String, Object> payload = payload(json, operation);
        return payload != null
            && "SUCCESS".equals(NewsletterMex.str(payload.get("result")));
    }

    public static BinaryNode buildFetchQuery(String iqId, String sid,
                                             Collection<String> jids) {
        List<BinaryNode> users = new ArrayList<>();
        for (String jid : jids) {
            users.add(new BinaryNode("user", Map.of("jid", jid), null));
        }
        return usync(iqId, sid,
            List.of(new BinaryNode("username", Map.of(), null)), users);
    }

    public static Map<String, String> parseFetchResult(BinaryNode resultIq) {
        Map<String, String> out = new LinkedHashMap<>();
        BinaryNode list = usyncList(resultIq);
        if (list == null) return out;
        for (BinaryNode user : list.children("user")) {
            String jid = user.attr("jid");
            if (jid == null) continue;
            BinaryNode username = user.child("username");
            String value = username == null ? null : username.textContent();
            out.put(jid, value == null || value.isBlank()
                ? null : normalize(value.trim()));
        }
        return out;
    }

    public static BinaryNode buildResolveQuery(String iqId, String sid,
                                               String username, String key) {
        Map<String, String> contactAttrs = key == null || key.isBlank()
            ? Map.of("username", username)
            : Map.of("username", username, "pin", key);
        BinaryNode user = new BinaryNode("user", Map.of(),
            List.of(new BinaryNode("contact", contactAttrs, null)));
        return usync(iqId, sid,
            List.of(new BinaryNode("contact",
                Map.of("addressing_mode", "lid"), null)),
            List.of(user));
    }

    public static Resolved parseResolveResult(BinaryNode resultIq,
                                              String username) {
        BinaryNode list = usyncList(resultIq);
        if (list == null) return null;
        List<BinaryNode> users = list.children("user");
        if (users.size() != 1) return null;
        BinaryNode user = users.get(0);
        BinaryNode contact = user.child("contact");
        if (contact == null || "out".equals(contact.attr("type"))) return null;
        String jid = user.attr("jid");
        if (jid == null || jid.isBlank()) {
            return new Resolved(null, normalize(username), true);
        }
        Jid parsed = Jid.parse(jid);
        String lid = parsed == null ? jid
            : parsed.user() + "@" + parsed.server();
        String resolved = contact.attr("username");
        return new Resolved(lid,
            resolved == null || resolved.isBlank()
                ? normalize(username) : normalize(resolved), false);
    }

    private static BinaryNode usync(String iqId, String sid,
                                    List<BinaryNode> query,
                                    List<BinaryNode> users) {
        BinaryNode usync = new BinaryNode("usync",
            Map.of("sid", sid, "mode", "query", "last", "true",
                "index", "0", "context", "interactive"),
            List.of(
                new BinaryNode("query", Map.of(), query),
                new BinaryNode("list", Map.of(), users)));
        return new BinaryNode("iq",
            Map.of("xmlns", "usync", "type", "get",
                "to", Jid.SERVER_WHATSAPP, "id", iqId),
            List.of(usync));
    }

    private static BinaryNode usyncList(BinaryNode resultIq) {
        if (resultIq == null) return null;
        BinaryNode usync = resultIq.child("usync");
        return usync == null ? null : usync.child("list");
    }

    private static Map<String, Object> payload(String json, String operation) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        if (root == null) return null;
        Map<String, Object> direct = NewsletterMex.map(root.get(operation));
        if (direct != null) return direct;
        Map<String, Object> data = NewsletterMex.map(root.get("data"));
        if (data != null) {
            Map<String, Object> nested = NewsletterMex.map(data.get(operation));
            if (nested != null) return nested;
        }
        return root;
    }
}
