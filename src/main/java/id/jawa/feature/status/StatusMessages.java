package id.jawa.feature.status;

import com.google.protobuf.ByteString;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builders and classifiers for personal Status, group Status, Status
 * mentions, Status deletion, and the Status-audience privacy IQ.
 */
public final class StatusMessages {

    public static final String STATUS_BROADCAST_JID = "status@broadcast";
    public static final int MAX_STATUS_MENTIONS = 5;

    private StatusMessages() {}

    public enum StatusKind {
        NONE,
        PERSONAL,
        GROUP,
        CHANNEL
    }

    /** Explicit audience and mention targets for a personal Status post. */
    public record StatusSendOptions(List<String> audienceJids,
                                    List<String> mentionJids) {
        public StatusSendOptions {
            audienceJids = normalizeUsers(audienceJids, false);
            mentionJids = normalizeMentions(mentionJids);
        }

        public static StatusSendOptions audience(List<String> audienceJids) {
            return new StatusSendOptions(audienceJids, List.of());
        }

        public static StatusSendOptions of(List<String> audienceJids,
                                           List<String> mentionJids) {
            return new StatusSendOptions(audienceJids, mentionJids);
        }
    }

    /**
     * Normalizes bare user JIDs and rejects a mixed PN/LID audience. The
     * caller resolves known PN users to LID first when it wants LID
     * addressing; silently mixing both domains can make the server reject
     * the whole Status fan-out.
     */
    public static List<String> normalizeAudience(List<String> audienceJids) {
        List<String> users = normalizeUsers(audienceJids, false);
        boolean hasLid = users.stream().anyMatch(j -> j.endsWith("@lid"));
        boolean hasPn = users.stream().anyMatch(j -> j.endsWith("@s.whatsapp.net"));
        if (hasLid && hasPn) {
            throw new IllegalArgumentException(
                "status audience mixes LID and PN JIDs; resolve it to one addressing domain first");
        }
        return users;
    }

    public static List<String> normalizeMentions(List<String> mentionJids) {
        if (mentionJids == null || mentionJids.isEmpty()) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String raw : mentionJids) {
            String jid = bare(raw);
            if (jid == null) continue;
            if (!jid.endsWith("@s.whatsapp.net")
                    && !jid.endsWith("@lid")
                    && !jid.endsWith("@g.us")) {
                throw new IllegalArgumentException("invalid status mention JID: " + raw);
            }
            out.add(jid);
        }
        if (out.size() > MAX_STATUS_MENTIONS) {
            throw new IllegalArgumentException(
                "status mentions are limited to " + MAX_STATUS_MENTIONS + " targets");
        }
        return List.copyOf(out);
    }

    private static List<String> normalizeUsers(List<String> jids, boolean allowEmpty) {
        if (jids == null || jids.isEmpty()) {
            if (allowEmpty) return List.of();
            throw new IllegalArgumentException("status audience must not be empty");
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String raw : jids) {
            String jid = bare(raw);
            if (jid == null) continue;
            if (!jid.endsWith("@s.whatsapp.net") && !jid.endsWith("@lid")) {
                throw new IllegalArgumentException("invalid status audience JID: " + raw);
            }
            out.add(jid);
        }
        if (out.isEmpty() && !allowEmpty) {
            throw new IllegalArgumentException("status audience must not be empty");
        }
        return List.copyOf(out);
    }

    public static String bare(String jid) {
        if (jid == null || jid.isBlank()) return null;
        String value = jid.trim();
        int at = value.indexOf('@');
        if (at <= 0 || at == value.length() - 1) return null;
        String user = value.substring(0, at);
        String server = value.substring(at + 1);
        int colon = user.indexOf(':');
        if (colon >= 0) user = user.substring(0, colon);
        int dot = user.indexOf('.');
        if (dot >= 0) user = user.substring(0, dot);
        if (user.isBlank() || server.isBlank()) return null;
        return user + "@" + server;
    }

    /** Wraps content for a group Status post and marks its context info. */
    public static Wa.Message groupStatusMessage(Wa.Message inner) {
        Objects.requireNonNull(inner, "inner");
        Wa.Message marked = withGroupStatusContext(inner);
        return Wa.Message.newBuilder()
            .setGroupStatusMessageV2(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(marked))
            .build();
    }

    private static Wa.Message withGroupStatusContext(Wa.Message inner) {
        if (inner.hasExtendedTextMessage()) {
            var ext = inner.getExtendedTextMessage().toBuilder();
            var context = ext.hasContextInfo()
                ? ext.getContextInfo().toBuilder()
                : Wa.ContextInfo.newBuilder();
            context.setIsGroupStatus(true);
            ext.setContextInfo(context);
            return inner.toBuilder().setExtendedTextMessage(ext).build();
        }
        if (inner.hasImageMessage()) {
            var image = inner.getImageMessage().toBuilder();
            var context = image.hasContextInfo()
                ? image.getContextInfo().toBuilder()
                : Wa.ContextInfo.newBuilder();
            context.setIsGroupStatus(true);
            image.setContextInfo(context);
            return inner.toBuilder().setImageMessage(image).build();
        }
        if (inner.hasVideoMessage()) {
            var video = inner.getVideoMessage().toBuilder();
            var context = video.hasContextInfo()
                ? video.getContextInfo().toBuilder()
                : Wa.ContextInfo.newBuilder();
            context.setIsGroupStatus(true);
            video.setContextInfo(context);
            return inner.toBuilder().setVideoMessage(video).build();
        }
        if (inner.hasAudioMessage()) {
            var audio = inner.getAudioMessage().toBuilder();
            var context = audio.hasContextInfo()
                ? audio.getContextInfo().toBuilder()
                : Wa.ContextInfo.newBuilder();
            context.setIsGroupStatus(true);
            audio.setContextInfo(context);
            return inner.toBuilder().setAudioMessage(audio).build();
        }
        if (inner.hasDocumentMessage()) {
            var document = inner.getDocumentMessage().toBuilder();
            var context = document.hasContextInfo()
                ? document.getContextInfo().toBuilder()
                : Wa.ContextInfo.newBuilder();
            context.setIsGroupStatus(true);
            document.setContextInfo(context);
            return inner.toBuilder().setDocumentMessage(document).build();
        }
        return inner;
    }

    /** Mention notice for one contact or group, pointing at the Status post. */
    public static Wa.Message statusMentionMessage(String targetJid,
                                                  String statusMsgId,
                                                  String ownJid) {
        String target = bare(targetJid);
        if (target == null || statusMsgId == null || statusMsgId.isBlank()) {
            throw new IllegalArgumentException("status mention target and message id are required");
        }
        Wa.MessageKey.Builder key = Wa.MessageKey.newBuilder()
            .setRemoteJid(STATUS_BROADCAST_JID)
            .setFromMe(true)
            .setId(statusMsgId);
        String own = bare(ownJid);
        if (own != null) key.setParticipant(own);

        Wa.Message protocol = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(key)
                .setType(Wa.Message.ProtocolMessage.Type.STATUS_MENTION_MESSAGE)
                .setTimestampMs(System.currentTimeMillis()))
            .build();
        Wa.Message.FutureProofMessage wrapper =
            Wa.Message.FutureProofMessage.newBuilder().setMessage(protocol).build();
        Wa.Message.Builder out = Wa.Message.newBuilder()
            .setMessageContextInfo(Wa.MessageContextInfo.newBuilder()
                .setMessageSecret(ByteString.copyFrom(Bytes.random(32))));
        if (target.endsWith("@g.us")) {
            out.setGroupStatusMentionMessage(wrapper);
        } else {
            out.setStatusMentionMessage(wrapper);
        }
        return out.build();
    }

    /** Revoke protocol message for a personal or group Status. */
    public static Wa.Message revokeMessage(String chatJid, String statusMsgId,
                                           String authorJid, boolean fromMe) {
        if (chatJid == null || chatJid.isBlank()
                || statusMsgId == null || statusMsgId.isBlank()) {
            throw new IllegalArgumentException("status chat JID and message id are required");
        }
        Wa.MessageKey.Builder key = Wa.MessageKey.newBuilder()
            .setRemoteJid(chatJid)
            .setFromMe(fromMe)
            .setId(statusMsgId);
        String author = bare(authorJid);
        if (!fromMe && author != null) key.setParticipant(author);
        return Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(key)
                .setType(Wa.Message.ProtocolMessage.Type.REVOKE))
            .build();
    }

    public static BinaryNode groupStatusMetaNode() {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("is_group_status", "true");
        attrs.put("origin", "group_status");
        return new BinaryNode("meta", attrs, null);
    }

    /** Mention list carried on the personal Status stanza. */
    public static BinaryNode mentionedUsersMetaNode(List<String> mentionJids) {
        List<String> mentions = normalizeMentions(mentionJids);
        if (mentions.isEmpty()) return null;
        List<BinaryNode> users = new ArrayList<>();
        for (String jid : mentions) {
            users.add(new BinaryNode("to", Map.of("jid", jid), null));
        }
        BinaryNode mentioned = new BinaryNode("mentioned_users", Map.of(), users);
        return new BinaryNode("meta", Map.of(), List.of(mentioned));
    }

    /**
     * Status-audience privacy setter IQ. This is deliberately separate from
     * the general privacy category named {@code status}, which controls the
     * About text rather than who can view Status updates.
     */
    public static BinaryNode statusPrivacySetterIq(String iqId, String type,
                                                   List<String> userJids) {
        String normalizedType = normalizePrivacyType(type);
        List<String> users = "contacts".equals(normalizedType)
            ? List.of()
            : normalizeUsers(userJids, true);
        List<BinaryNode> userNodes = new ArrayList<>();
        for (String jid : users) {
            userNodes.add(new BinaryNode("user", Map.of("jid", jid), null));
        }
        BinaryNode list = new BinaryNode("list",
            Map.of("type", normalizedType),
            userNodes.isEmpty() ? null : userNodes);
        BinaryNode privacy = new BinaryNode("privacy", Map.of(), List.of(list));
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", "s.whatsapp.net");
        attrs.put("type", "set");
        attrs.put("xmlns", "status");
        attrs.put("id", iqId);
        return new BinaryNode("iq", attrs, List.of(privacy));
    }

    public static String normalizePrivacyType(String type) {
        if (type == null) throw new IllegalArgumentException("status privacy type is required");
        return switch (type.trim().toLowerCase()) {
            case "contacts", "contact" -> "contacts";
            case "whitelist", "allowlist", "allow_list", "only_share_with" -> "whitelist";
            case "blacklist", "denylist", "deny_list", "contacts_except" -> "blacklist";
            default -> throw new IllegalArgumentException(
                "status privacy type must be contacts, whitelist, or blacklist: " + type);
        };
    }

    /** Classifies an inbound stanza without decrypting it. */
    public static StatusKind classify(BinaryNode stanza) {
        if (stanza == null) return StatusKind.NONE;
        String from = stanza.attr("from");
        boolean statusTag = "status".equals(stanza.tag());
        if (STATUS_BROADCAST_JID.equals(from)) return StatusKind.PERSONAL;
        if (from != null && from.endsWith("@newsletter") && statusTag) {
            return StatusKind.CHANNEL;
        }
        if (from != null && from.endsWith("@g.us")
                && (statusTag || hasGroupStatusMeta(stanza))) {
            return StatusKind.GROUP;
        }
        return StatusKind.NONE;
    }

    public static boolean hasGroupStatusMeta(BinaryNode stanza) {
        if (stanza == null) return false;
        BinaryNode meta = stanza.child("meta");
        return meta != null && "true".equalsIgnoreCase(meta.attr("is_group_status"));
    }

    public static boolean hasStatusSessionScope(BinaryNode stanza) {
        if (stanza == null) return false;
        BinaryNode meta = stanza.child("meta");
        return meta != null && "status".equals(meta.attr("session_scope"));
    }

    /** True when a decrypted payload is a Status mention notice. */
    public static boolean isStatusMention(Wa.Message message) {
        if (message == null) return false;
        if (message.hasStatusMentionMessage() || message.hasGroupStatusMentionMessage()) {
            return true;
        }
        Wa.Message inner = unwrapStatusWrapper(message);
        return inner != null && inner.hasProtocolMessage()
            && inner.getProtocolMessage().getType()
                == Wa.Message.ProtocolMessage.Type.STATUS_MENTION_MESSAGE;
    }

    /** Unwraps group Status and Status-mention future-proof wrappers. */
    public static Wa.Message unwrapStatusWrapper(Wa.Message message) {
        if (message == null) return null;
        if (message.hasGroupStatusMessageV2()
                && message.getGroupStatusMessageV2().hasMessage()) {
            return message.getGroupStatusMessageV2().getMessage();
        }
        if (message.hasGroupStatusMessage()
                && message.getGroupStatusMessage().hasMessage()) {
            return message.getGroupStatusMessage().getMessage();
        }
        if (message.hasStatusMentionMessage()
                && message.getStatusMentionMessage().hasMessage()) {
            return message.getStatusMentionMessage().getMessage();
        }
        if (message.hasGroupStatusMentionMessage()
                && message.getGroupStatusMentionMessage().hasMessage()) {
            return message.getGroupStatusMentionMessage().getMessage();
        }
        return message;
    }

    public static boolean isGroupStatusPayload(Wa.Message message) {
        return message != null
            && (message.hasGroupStatusMessageV2() || message.hasGroupStatusMessage());
    }

    /** Convenience text builder kept here for service-level callers. */
    public static Wa.Message text(String text, int backgroundArgb, int fontType) {
        return MessageEncoder.statusTextMessage(text, backgroundArgb, fontType);
    }
}
