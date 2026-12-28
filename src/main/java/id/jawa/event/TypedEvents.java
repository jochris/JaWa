package id.jawa.event;

import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TypedEvents {

    private TypedEvents() {}

    public enum GroupAction {
        ADD, REMOVE, PROMOTE, DEMOTE, LEAVE, SUBJECT, DESCRIPTION,
        ANNOUNCE, RESTRICT, EPHEMERAL, INVITE, OTHER
    }

    public record GroupParticipantEvent(String groupJid, GroupAction action,
                                        List<String> participants,
                                        String actorJid, long timestamp,
                                        BinaryNode raw) {}

    public enum PresenceState {
        AVAILABLE, UNAVAILABLE, COMPOSING, PAUSED, RECORDING
    }

    public record PresenceEvent(String jid, String chatJid,
                                PresenceState state, long lastSeen,
                                String pushName, BinaryNode raw) {}

    public enum MessageUpdateKind {
        EDIT, REVOKE, PIN, UNPIN, KEEP, UNKEEP, REACTION
    }

    public record MessageUpdateEvent(String chatJid, String senderJid,
                                     String msgId, MessageUpdateKind kind,
                                     String targetMsgId, Wa.Message message,
                                     String text, long timestamp) {}

    public record ChatUpsertEvent(String jid, Boolean archived, Boolean pinned,
                                  Boolean muted, Boolean read, boolean deleted,
                                  boolean cleared, Integer unreadCount,
                                  String name, long timestamp) {}

    public record ContactUpsertEvent(String jid, String lidJid, String pnJid,
                                     String fullName, String firstName,
                                     String username, String pushName,
                                     boolean deleted, long timestamp) {}

    public static GroupParticipantEvent groupEvent(BinaryNode node) {
        if (node == null || !"notification".equals(node.tag())) return null;
        String from = node.attr("from");
        if (from == null || !from.endsWith("@g.us")) return null;
        for (BinaryNode child : node.childrenList()) {
            GroupAction action = switch (child.tag()) {
                case "add" -> GroupAction.ADD;
                case "remove" -> GroupAction.REMOVE;
                case "promote" -> GroupAction.PROMOTE;
                case "demote" -> GroupAction.DEMOTE;
                case "leave" -> GroupAction.LEAVE;
                case "subject" -> GroupAction.SUBJECT;
                case "description" -> GroupAction.DESCRIPTION;
                case "announcement" -> GroupAction.ANNOUNCE;
                case "locked" -> GroupAction.RESTRICT;
                case "ephemeral", "not_ephemeral" -> GroupAction.EPHEMERAL;
                case "invite" -> GroupAction.INVITE;
                default -> null;
            };
            if (action == null) continue;
            List<String> participants = new ArrayList<>();
            for (BinaryNode p : child.childrenList()) {
                String jid = p.attr("jid");
                if (jid == null) jid = p.attr("lid");
                if (jid == null) jid = p.attr("pn");
                if (jid != null) participants.add(jid);
            }
            if (participants.isEmpty() && child.attr("jid") != null) {
                participants.add(child.attr("jid"));
            }
            String actor = node.attr("participant");
            if (actor == null) actor = child.attr("author");
            if (actor == null) actor = node.attr("author");
            return new GroupParticipantEvent(from, action,
                List.copyOf(participants), actor, parseLong(node.attr("t")), node);
        }
        return null;
    }

    public static PresenceEvent presenceEvent(BinaryNode node) {
        if (node == null) return null;
        if ("presence".equals(node.tag())) {
            String from = node.attr("from");
            if (from == null) return null;
            PresenceState state = "unavailable".equals(node.attr("type"))
                ? PresenceState.UNAVAILABLE : PresenceState.AVAILABLE;
            return new PresenceEvent(from, from, state,
                parseLong(node.attr("last")), node.attr("name"), node);
        }
        if ("chatstate".equals(node.tag())) {
            String from = node.attr("from");
            if (from == null) return null;
            String participant = node.attr("participant");
            PresenceState state = PresenceState.PAUSED;
            for (BinaryNode child : node.childrenList()) {
                if ("composing".equals(child.tag())) {
                    state = "audio".equals(child.attr("media"))
                        ? PresenceState.RECORDING : PresenceState.COMPOSING;
                } else if ("paused".equals(child.tag())) {
                    state = PresenceState.PAUSED;
                }
            }
            return new PresenceEvent(participant != null ? participant : from,
                from, state, 0L, null, node);
        }
        return null;
    }

    public static MessageUpdateEvent messageUpdate(MessageReceiver.Decoded decoded) {
        if (decoded == null || decoded.message() == null) return null;
        Wa.Message msg = unwrap(decoded.message());
        if (msg == null) return null;
        if (msg.hasProtocolMessage()) {
            Wa.Message.ProtocolMessage pm = msg.getProtocolMessage();
            String target = pm.hasKey() ? pm.getKey().getId() : null;
            if (pm.getType() == Wa.Message.ProtocolMessage.Type.MESSAGE_EDIT) {
                Wa.Message edited = pm.hasEditedMessage()
                    ? pm.getEditedMessage() : null;
                return new MessageUpdateEvent(decoded.chatJid(),
                    decoded.senderJid(), decoded.msgId(), MessageUpdateKind.EDIT,
                    target, edited, textOf(edited), decoded.timestamp());
            }
            if (pm.getType() == Wa.Message.ProtocolMessage.Type.REVOKE) {
                return new MessageUpdateEvent(decoded.chatJid(),
                    decoded.senderJid(), decoded.msgId(), MessageUpdateKind.REVOKE,
                    target, null, null, decoded.timestamp());
            }
        }
        if (msg.hasPinInChatMessage()) {
            Wa.Message.PinInChatMessage pin = msg.getPinInChatMessage();
            MessageUpdateKind kind =
                pin.getType() == Wa.Message.PinInChatMessage.Type.UNPIN_FOR_ALL
                    ? MessageUpdateKind.UNPIN : MessageUpdateKind.PIN;
            return new MessageUpdateEvent(decoded.chatJid(), decoded.senderJid(),
                decoded.msgId(), kind,
                pin.hasKey() ? pin.getKey().getId() : null, msg, null,
                decoded.timestamp());
        }
        if (msg.hasKeepInChatMessage()) {
            Wa.Message.KeepInChatMessage keep = msg.getKeepInChatMessage();
            MessageUpdateKind kind = keep.getKeepType() == Wa.KeepType.UNDO_KEEP_FOR_ALL
                ? MessageUpdateKind.UNKEEP : MessageUpdateKind.KEEP;
            return new MessageUpdateEvent(decoded.chatJid(), decoded.senderJid(),
                decoded.msgId(), kind,
                keep.hasKey() ? keep.getKey().getId() : null, msg, null,
                decoded.timestamp());
        }
        if (msg.hasReactionMessage()) {
            Wa.Message.ReactionMessage reaction = msg.getReactionMessage();
            return new MessageUpdateEvent(decoded.chatJid(), decoded.senderJid(),
                decoded.msgId(), MessageUpdateKind.REACTION,
                reaction.hasKey() ? reaction.getKey().getId() : null, msg,
                reaction.getText(), decoded.timestamp());
        }
        return null;
    }

    public static List<Object> appStateEvents(AppStateProcessor.Mutation mutation) {
        List<Object> out = new ArrayList<>();
        if (mutation == null || mutation.action() == null) return out;
        List<String> index = parseIndex(mutation.action().getIndex().toByteArray());
        String key = index.isEmpty() ? "" : index.get(0);
        String jid = index.size() > 1 ? index.get(1) : null;
        Wa.SyncActionValue value = mutation.action().hasValue()
            ? mutation.action().getValue() : null;
        long ts = value != null ? value.getTimestamp() : 0L;
        boolean removed = mutation.operation()
            == Wa.SyncdMutation.SyncdOperation.REMOVE;
        if (value != null && value.hasContactAction()) {
            Wa.SyncActionValue.ContactAction contact = value.getContactAction();
            String contactJid = jid;
            if (contactJid == null) contactJid = contact.getPnJid();
            if (contactJid == null || contactJid.isBlank()) {
                contactJid = contact.getLidJid();
            }
            out.add(new ContactUpsertEvent(contactJid, emptyToNull(contact.getLidJid()),
                emptyToNull(contact.getPnJid()), emptyToNull(contact.getFullName()),
                emptyToNull(contact.getFirstName()), emptyToNull(contact.getUsername()),
                null, removed, ts));
            return out;
        }
        if (jid == null || value == null) return out;
        Boolean archived = value.hasArchiveChatAction()
            ? value.getArchiveChatAction().getArchived() : null;
        Boolean pinned = value.hasPinAction()
            ? value.getPinAction().getPinned() : null;
        Boolean muted = value.hasMuteAction()
            ? value.getMuteAction().getMuted() : null;
        Boolean read = value.hasMarkChatAsReadAction()
            ? value.getMarkChatAsReadAction().getRead() : null;
        boolean deleted = value.hasDeleteChatAction()
            || "deleteChat".equals(key);
        boolean cleared = value.hasClearChatAction()
            || "clearChat".equals(key);
        if (archived != null || pinned != null || muted != null || read != null
                || deleted || cleared) {
            out.add(new ChatUpsertEvent(jid, archived, pinned, muted, read,
                deleted || removed && deleted, cleared, null, null, ts));
        }
        return out;
    }

    public static List<Object> historyEvents(HistorySyncManager.Chunk chunk) {
        List<Object> out = new ArrayList<>();
        if (chunk == null) return out;
        for (Wa.Conversation conversation : chunk.conversations()) {
            if (conversation.getId().isBlank()) continue;
            out.add(new ChatUpsertEvent(conversation.getId(),
                conversation.hasArchived() ? conversation.getArchived() : null,
                conversation.hasPinned() ? conversation.getPinned() > 0 : null,
                conversation.hasMuteEndTime()
                    ? conversation.getMuteEndTime() > System.currentTimeMillis()
                    : null,
                conversation.hasMarkedAsUnread()
                    ? !conversation.getMarkedAsUnread() : null,
                false, false,
                conversation.hasUnreadCount()
                    ? (int) conversation.getUnreadCount() : null,
                emptyToNull(conversation.getName()),
                conversation.getConversationTimestamp()));
        }
        for (Wa.Pushname pushname : chunk.pushnames()) {
            if (pushname.getId().isBlank()) continue;
            out.add(new ContactUpsertEvent(pushname.getId(), null, null, null,
                null, null, emptyToNull(pushname.getPushname()), false, 0L));
        }
        return out;
    }

    static List<String> parseIndex(byte[] index) {
        List<String> out = new ArrayList<>();
        if (index == null || index.length == 0) return out;
        String json = new String(index, StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        while (matcher.find()) {
            out.add(matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\"));
        }
        return out;
    }

    private static Wa.Message unwrap(Wa.Message msg) {
        Wa.Message current = msg;
        for (int i = 0; i < 5 && current != null; i++) {
            if (current.hasEphemeralMessage()
                    && current.getEphemeralMessage().hasMessage()) {
                current = current.getEphemeralMessage().getMessage();
            } else if (current.hasDeviceSentMessage()
                    && current.getDeviceSentMessage().hasMessage()) {
                current = current.getDeviceSentMessage().getMessage();
            } else if (current.hasViewOnceMessage()
                    && current.getViewOnceMessage().hasMessage()) {
                current = current.getViewOnceMessage().getMessage();
            } else if (current.hasViewOnceMessageV2()
                    && current.getViewOnceMessageV2().hasMessage()) {
                current = current.getViewOnceMessageV2().getMessage();
            } else if (current.hasEditedMessage()
                    && current.getEditedMessage().hasMessage()) {
                current = current.getEditedMessage().getMessage();
            } else {
                return current;
            }
        }
        return current;
    }

    private static String textOf(Wa.Message msg) {
        if (msg == null) return null;
        Wa.Message inner = unwrap(msg);
        if (inner == null) return null;
        if (!inner.getConversation().isBlank()) return inner.getConversation();
        if (inner.hasExtendedTextMessage()) {
            return inner.getExtendedTextMessage().getText();
        }
        return null;
    }

    private static long parseLong(String value) {
        if (value == null || value.isBlank()) return 0L;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
