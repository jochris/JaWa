package id.jawa.feature.newsletter;

import id.jawa.domain.model.NewsletterAdminInfo;
import id.jawa.domain.model.NewsletterAdminInvite;
import id.jawa.domain.model.NewsletterFollower;
import id.jawa.domain.model.NewsletterMetadata;
import id.jawa.domain.model.NewsletterPollVoter;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MEX (Meta GraphQL) operation IDs, variable builders, and response parsers
 * for newsletter/channel administration.
 * <p>
 * The persisted doc IDs track the current WhatsApp Web / zapo operation set;
 * the older follow/unfollow/mute/fetch IDs JaWa shipped with no longer match
 * the operations the server resolves.
 */
public final class NewsletterMex {

    public static final String CREATE = "25149874324715067";
    public static final String UPDATE = "24250201037901610";
    public static final String DELETE = "30062808666639665";
    public static final String FETCH = "27456920720571478";
    public static final String JOIN = "24404358912487870";
    public static final String LEAVE = "9767147403369991";
    public static final String UPDATE_USER_SETTING = "31938993655691868";
    public static final String FETCH_ADMIN_INFO = "26278439461859188";
    public static final String FETCH_ADMIN_CAPABILITIES = "9801384413216421";
    public static final String FETCH_FOLLOWERS = "27472091235714801";
    public static final String FETCH_PENDING_INVITES = "28049623068067370";
    public static final String CREATE_ADMIN_INVITE = "9387141988078609";
    public static final String ACCEPT_ADMIN_INVITE = "9580828702035549";
    public static final String REVOKE_ADMIN_INVITE = "9656078347839416";
    public static final String DEMOTE_ADMIN = "9880997548630971";
    public static final String CHANGE_OWNER = "9546742745432473";
    public static final String FETCH_POLL_VOTERS = "9407762219322536";
    public static final String FETCH_REACTION_SENDERS = "29575462448733991";

    public static final String MUTE_ADMIN_ACTIVITY = "MUTE_ADMIN_ACTIVITY";
    public static final String MUTE_FOLLOWER_ACTIVITY = "MUTE_FOLLOWER_ACTIVITY";

    private NewsletterMex() {}

    // ---- variable builders ----

    public static String createVars(String name, String description, byte[] pictureJpeg) {
        StringBuilder input = new StringBuilder("{\"name\":").append(jsonString(name));
        if (description != null) {
            input.append(",\"description\":").append(jsonString(description));
        }
        if (pictureJpeg != null && pictureJpeg.length > 0) {
            input.append(",\"picture\":")
                .append(jsonString(Base64.getEncoder().encodeToString(pictureJpeg)));
        }
        return "{\"input\":" + input.append('}') + "}";
    }

    /**
     * Update variables. A null name/description leaves the field untouched;
     * picture uses a tri-state: {@code pictureTouched=false} leaves it,
     * {@code pictureTouched=true} with null bytes removes it.
     */
    public static String updateVars(String newsletterJid, String name, String description,
                                    boolean pictureTouched, byte[] pictureJpeg,
                                    String reactionCodesSetting) {
        StringBuilder updates = new StringBuilder("{");
        boolean first = true;
        if (name != null) {
            updates.append("\"name\":").append(jsonString(name));
            first = false;
        }
        if (description != null) {
            if (!first) updates.append(',');
            updates.append("\"description\":").append(jsonString(description));
            first = false;
        }
        if (pictureTouched) {
            if (!first) updates.append(',');
            updates.append("\"picture\":");
            updates.append(pictureJpeg == null
                ? "null"
                : jsonString(Base64.getEncoder().encodeToString(pictureJpeg)));
            first = false;
        }
        if (reactionCodesSetting != null) {
            if (!first) updates.append(',');
            updates.append("\"reaction_codes\":{\"value\":")
                .append(jsonString(reactionCodesSetting)).append('}');
        }
        updates.append('}');
        return "{\"newsletter_id\":" + jsonString(newsletterJid)
            + ",\"updates\":" + updates + "}";
    }

    public static String newsletterIdVars(String newsletterJid) {
        return "{\"newsletter_id\":" + jsonString(newsletterJid) + "}";
    }

    public static String newsletterUserVars(String newsletterJid, String userJid) {
        return "{\"newsletter_id\":" + jsonString(newsletterJid)
            + ",\"user_id\":" + jsonString(userJid) + "}";
    }

    public static String muteVars(String newsletterJid, boolean adminActivity, boolean mute) {
        return "{\"input\":{\"newsletter_id\":" + jsonString(newsletterJid)
            + ",\"type\":" + jsonString(adminActivity ? MUTE_ADMIN_ACTIVITY : MUTE_FOLLOWER_ACTIVITY)
            + ",\"value\":" + jsonString(mute ? "ON" : "OFF") + "}}";
    }

    public static String fetchVars(String key, boolean invite) {
        return "{\"fetch_creation_time\":true,\"fetch_full_image\":true,"
            + "\"fetch_pinned_messages\":false,\"fetch_status_metadata\":false,"
            + "\"fetch_viewer_metadata\":true,\"fetch_wamo_sub\":false,"
            + "\"input\":{\"key\":" + jsonString(key)
            + ",\"type\":" + jsonString(invite ? "INVITE" : "JID")
            + ",\"view_role\":\"GUEST\"}}";
    }

    public static String followersVars(String newsletterJid, int count) {
        return "{\"input\":{\"newsletter_id\":" + jsonString(newsletterJid)
            + ",\"count\":" + Math.max(1, count) + "}}";
    }

    public static String pollVotersVars(String newsletterJid, long serverId,
                                        String voteHashBase64, int limit) {
        return "{\"input\":{\"newsletter_id\":" + jsonString(newsletterJid)
            + ",\"server_id\":" + jsonString(String.valueOf(serverId))
            + ",\"vote_hash\":" + jsonString(voteHashBase64)
            + ",\"limit\":" + Math.max(1, limit) + "}}";
    }

    public static String reactionSendersVars(String newsletterJid, long serverId) {
        return "{\"input\":{\"id\":" + jsonString(newsletterJid)
            + ",\"server_id\":" + jsonString(String.valueOf(serverId)) + "}}";
    }

    public static String jsonString(String value) {
        if (value == null) return "null";
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    // ---- response parsers ----

    /** Parses a create/update/fetch envelope into channel metadata. */
    public static NewsletterMetadata parseMetadata(String json, String fallbackJid) {
        Map<String, Object> root = parseObject(json);
        if (root == null) return null;
        Map<String, Object> envelope = firstMap(root,
            "xwa2_newsletter_create", "xwa2_newsletter_update", "xwa2_newsletter");
        if (envelope == null) {
            if (root.containsKey("errors") || root.containsKey("data")) return null;
            envelope = root;
        }
        return metadataFromEnvelope(envelope, fallbackJid);
    }

    static NewsletterMetadata metadataFromEnvelope(Map<String, Object> envelope, String fallbackJid) {
        Map<String, Object> meta = map(envelope.get("thread_metadata"));
        Map<String, Object> viewer = map(envelope.get("viewer_metadata"));
        String id = str(envelope.get("id"));
        if (id == null) id = fallbackJid;
        String name = meta != null ? str(map(meta.get("name")) != null
            ? map(meta.get("name")).get("text") : null) : null;
        String desc = meta != null && map(meta.get("description")) != null
            ? str(map(meta.get("description")).get("text")) : null;
        String invite = meta != null ? str(meta.get("invite")) : null;
        String picture = null;
        if (meta != null) {
            Map<String, Object> pic = map(meta.get("picture"));
            if (pic == null) pic = map(meta.get("preview"));
            if (pic != null) picture = str(pic.get("direct_path"));
            if (picture != null && picture.isBlank()) picture = null;
        }
        String role = viewer != null ? str(viewer.get("role")) : null;
        boolean muted = false;
        if (viewer != null) {
            for (Object setting : list(viewer.get("settings"))) {
                Map<String, Object> s = map(setting);
                if (s != null && "ON".equalsIgnoreCase(str(s.get("value")))) muted = true;
            }
            if (!muted) muted = "ON".equalsIgnoreCase(str(viewer.get("mute")));
        }
        long creation = meta != null ? num(meta.get("creation_time")) : 0L;
        int subscribers = meta != null ? (int) num(meta.get("subscribers_count")) : 0;
        if (id == null && name == null) return null;
        return new NewsletterMetadata(id, name, desc, invite, creation, subscribers,
            role, muted, picture);
    }

    public static NewsletterAdminInfo parseAdminInfo(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> admin = root != null ? map(root.get("xwa2_newsletter_admin")) : null;
        if (admin == null) return new NewsletterAdminInfo(0, null, null);
        Map<String, Object> profile = map(admin.get("admin_profile"));
        String picPath = null;
        if (profile != null && map(profile.get("picture")) != null) {
            picPath = str(map(profile.get("picture")).get("direct_path"));
        }
        return new NewsletterAdminInfo(
            (int) num(admin.get("admin_count")),
            profile != null ? str(profile.get("name")) : null,
            picPath);
    }

    public static Set<String> parseAdminCapabilities(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> admin = root != null ? map(root.get("xwa2_newsletter_admin")) : null;
        Set<String> out = new LinkedHashSet<>();
        if (admin != null) {
            for (Object cap : list(admin.get("capabilities"))) {
                String s = str(cap);
                if (s != null) out.add(s);
            }
        }
        return out;
    }

    public static List<String> parsePendingInvites(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> admin = root != null ? map(root.get("xwa2_newsletter_admin")) : null;
        List<String> out = new ArrayList<>();
        if (admin != null) {
            for (Object invite : list(admin.get("pending_admin_invites"))) {
                Map<String, Object> user = map(map(invite) != null
                    ? map(invite).get("user") : null);
                String id = user != null ? str(user.get("id")) : null;
                if (id != null) out.add(id);
            }
        }
        return out;
    }

    public static NewsletterAdminInvite parseAdminInvite(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> invite = root != null
            ? map(root.get("xwa2_newsletter_admin_invite_create")) : null;
        if (invite == null) return new NewsletterAdminInvite(null, 0L);
        return new NewsletterAdminInvite(str(invite.get("id")),
            num(invite.get("invite_expiration_time")));
    }

    public static List<NewsletterFollower> parseFollowers(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> wrap = root != null ? map(root.get("xwa2_newsletter_followers")) : null;
        Map<String, Object> followers = wrap != null ? map(wrap.get("followers")) : null;
        List<NewsletterFollower> out = new ArrayList<>();
        if (followers == null) return out;
        for (Object edgeObj : list(followers.get("edges"))) {
            Map<String, Object> edge = map(edgeObj);
            Map<String, Object> node = edge != null ? map(edge.get("node")) : null;
            if (node == null || str(node.get("id")) == null) continue;
            Map<String, Object> username = map(node.get("username_info"));
            Map<String, Object> adminProfile = map(edge.get("admin_profile"));
            out.add(new NewsletterFollower(
                str(node.get("id")),
                str(node.get("display_name")),
                str(edge.get("role")),
                str(node.get("pn")),
                username != null ? str(username.get("username")) : null,
                num(edge.get("follow_time")),
                adminProfile != null ? str(adminProfile.get("name")) : null));
        }
        return out;
    }

    /** Vote hash (base64 as sent) to voters, in server order. */
    public static Map<String, List<NewsletterPollVoter>> parsePollVoters(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> voterList = root != null ? map(root.get("voter_list")) : null;
        Map<String, List<NewsletterPollVoter>> out = new LinkedHashMap<>();
        if (voterList == null) return out;
        for (Object groupObj : list(voterList.get("votes"))) {
            Map<String, Object> group = map(groupObj);
            if (group == null || str(group.get("vote_hash")) == null) continue;
            Map<String, Object> inner = map(group.get("voter_list"));
            List<NewsletterPollVoter> voters = new ArrayList<>();
            if (inner != null) {
                for (Object edgeObj : list(inner.get("edges"))) {
                    Map<String, Object> edge = map(edgeObj);
                    Map<String, Object> node = edge != null ? map(edge.get("node")) : null;
                    if (node == null || str(node.get("id")) == null) continue;
                    long micros = num(edge.get("action_time"));
                    voters.add(new NewsletterPollVoter(str(node.get("id")),
                        micros > 0 ? micros / 1_000_000L : 0L));
                }
            }
            out.put(str(group.get("vote_hash")), voters);
        }
        return out;
    }

    /** Reaction code to sender identity JIDs. */
    public static Map<String, List<String>> parseReactionSenders(String json) {
        Map<String, Object> root = parseObject(json);
        Map<String, Object> wrap = root != null
            ? map(root.get("xwa2_newsletters_reaction_sender_list")) : null;
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (wrap == null) return out;
        for (Object entryObj : list(wrap.get("reactions"))) {
            Map<String, Object> entry = map(entryObj);
            if (entry == null) continue;
            Map<String, Object> senderList = map(entry.get("sender_list"));
            List<String> senders = new ArrayList<>();
            if (senderList != null) {
                for (Object edgeObj : list(senderList.get("edges"))) {
                    Map<String, Object> edge = map(edgeObj);
                    Map<String, Object> node = edge != null ? map(edge.get("node")) : null;
                    if (node != null && str(node.get("id")) != null) {
                        senders.add(str(node.get("id")));
                    }
                }
            }
            out.put(str(entry.get("reaction_code")) != null
                ? str(entry.get("reaction_code")) : "", senders);
        }
        return out;
    }

    // ---- minimal JSON parser (objects/arrays/strings/numbers/bools/null) ----

    public static Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            Object value = new JsonParser(json).parseValue();
            // MEX results sometimes nest the payload under "data".
            Map<String, Object> root = map(value);
            if (root != null && root.size() == 1 && map(root.get("data")) != null) {
                return map(root.get("data"));
            }
            return root;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object value) {
        return value instanceof List ? (List<Object>) value : List.of();
    }

    public static String str(Object value) {
        if (value == null) return null;
        if (value instanceof String s) return s;
        if (value instanceof Number n) {
            long l = n.longValue();
            return n.doubleValue() == l ? String.valueOf(l) : String.valueOf(n.doubleValue());
        }
        return String.valueOf(value);
    }

    public static long num(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.replaceAll("[^0-9-]", ""));
            } catch (NumberFormatException e) {
                return 0L;
            }
        }
        return 0L;
    }

    private static Map<String, Object> firstMap(Map<String, Object> root, String... keys) {
        for (String key : keys) {
            Map<String, Object> value = map(root.get(key));
            if (value != null) return value;
        }
        return null;
    }

    private static final class JsonParser {
        private final String s;
        private int pos;

        JsonParser(String s) { this.s = s; }

        Object parseValue() {
            skipWs();
            Object value = readValue();
            skipWs();
            return value;
        }

        private Object readValue() {
            if (pos >= s.length()) throw new IllegalArgumentException("unexpected end");
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> { expect("true"); yield Boolean.TRUE; }
                case 'f' -> { expect("false"); yield Boolean.FALSE; }
                case 'n' -> { expect("null"); yield null; }
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            Map<String, Object> out = new LinkedHashMap<>();
            pos++; // {
            skipWs();
            if (peek('}')) { pos++; return out; }
            while (true) {
                skipWs();
                String key = readString();
                skipWs();
                if (!peek(':')) throw new IllegalArgumentException("expected :");
                pos++;
                skipWs();
                out.put(key, readValue());
                skipWs();
                if (peek(',')) { pos++; continue; }
                if (peek('}')) { pos++; return out; }
                throw new IllegalArgumentException("expected , or }");
            }
        }

        private List<Object> readArray() {
            List<Object> out = new ArrayList<>();
            pos++; // [
            skipWs();
            if (peek(']')) { pos++; return out; }
            while (true) {
                skipWs();
                out.add(readValue());
                skipWs();
                if (peek(',')) { pos++; continue; }
                if (peek(']')) { pos++; return out; }
                throw new IllegalArgumentException("expected , or ]");
            }
        }

        private String readString() {
            if (!peek('"')) throw new IllegalArgumentException("expected string");
            pos++;
            StringBuilder out = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return out.toString();
                if (c == '\\' && pos < s.length()) {
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'u' -> {
                            if (pos + 4 <= s.length()) {
                                out.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                                pos += 4;
                            }
                        }
                        default -> out.append(esc);
                    }
                } else {
                    out.append(c);
                }
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private Number readNumber() {
            int start = pos;
            while (pos < s.length() && "-+0123456789.eE".indexOf(s.charAt(pos)) >= 0) pos++;
            String raw = s.substring(start, pos);
            try {
                return raw.contains(".") || raw.contains("e") || raw.contains("E")
                    ? (Number) Double.parseDouble(raw)
                    : (Number) Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad number: " + raw);
            }
        }

        private void expect(String literal) {
            if (!s.startsWith(literal, pos)) throw new IllegalArgumentException("expected " + literal);
            pos += literal.length();
        }

        private boolean peek(char c) {
            return pos < s.length() && s.charAt(pos) == c;
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }
    }
}
