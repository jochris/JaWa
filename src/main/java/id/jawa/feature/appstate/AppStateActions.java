package id.jawa.feature.appstate;

import id.jawa.proto.Wa;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Builders for the common outgoing app-state mutations, with the collection
 * and JSON index each action belongs to (same mapping Baileys/whatsmeow use).
 */
public final class AppStateActions {

    private AppStateActions() {}

    /** One not-yet-encoded outgoing mutation. */
    public record Pending(PatchName collection, List<String> index,
                          Wa.SyncdMutation.SyncdOperation operation,
                          Wa.SyncActionValue value) {
        public byte[] indexBytes() {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < index.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(escapeJson(index.get(i))).append('"');
            }
            return sb.append(']').toString().getBytes(StandardCharsets.UTF_8);
        }

        private static String escapeJson(String s) {
            return s.replace("\\", "\\\\").replace("\"", "\\\"");
        }
    }

    private static Wa.SyncActionValue.Builder baseValue() {
        return Wa.SyncActionValue.newBuilder().setTimestamp(System.currentTimeMillis());
    }

    private static Wa.SyncActionValue.SyncActionMessageRange range(long lastMessageTimestampSec) {
        Wa.SyncActionValue.SyncActionMessageRange.Builder range =
            Wa.SyncActionValue.SyncActionMessageRange.newBuilder();
        if (lastMessageTimestampSec > 0) {
            range.setLastMessageTimestamp(lastMessageTimestampSec);
            range.setLastSystemMessageTimestamp(lastMessageTimestampSec);
        }
        return range.build();
    }

    public static Pending pin(String chatJid, boolean pinned) {
        return new Pending(PatchName.REGULAR_LOW, List.of("pin_v1", chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setPinAction(Wa.SyncActionValue.PinAction.newBuilder()
                .setPinned(pinned)).build());
    }

    public static Pending archive(String chatJid, boolean archived, long lastMessageTimestampSec) {
        return new Pending(PatchName.REGULAR_LOW, List.of("archive", chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setArchiveChatAction(Wa.SyncActionValue.ArchiveChatAction.newBuilder()
                .setArchived(archived)
                .setMessageRange(range(lastMessageTimestampSec))).build());
    }

    /** {@code muteEndTimestampMs} 0 unmutes; use {@link Long#MAX_VALUE}-ish far future for forever. */
    public static Pending mute(String chatJid, long muteEndTimestampMs) {
        boolean muted = muteEndTimestampMs > System.currentTimeMillis();
        return new Pending(PatchName.REGULAR_HIGH, List.of("mute", chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setMuteAction(Wa.SyncActionValue.MuteAction.newBuilder()
                .setMuted(muted)
                .setMuteEndTimestamp(muted ? muteEndTimestampMs : 0)).build());
    }

    public static Pending markChatAsRead(String chatJid, boolean read, long lastMessageTimestampSec) {
        return new Pending(PatchName.REGULAR_LOW, List.of("markChatAsRead", chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setMarkChatAsReadAction(Wa.SyncActionValue.MarkChatAsReadAction.newBuilder()
                .setRead(read)
                .setMessageRange(range(lastMessageTimestampSec))).build());
    }

    public static Pending saveContact(String chatJid, String fullName, String firstName) {
        Wa.SyncActionValue.ContactAction.Builder contact =
            Wa.SyncActionValue.ContactAction.newBuilder();
        if (fullName != null) contact.setFullName(fullName);
        if (firstName != null) contact.setFirstName(firstName);
        if (chatJid.endsWith("@lid")) contact.setLidJid(chatJid);
        else contact.setPnJid(chatJid);
        return new Pending(PatchName.CRITICAL_UNBLOCK_LOW, List.of("contact", chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setContactAction(contact).build());
    }

    public static Pending removeContact(String chatJid) {
        return new Pending(PatchName.CRITICAL_UNBLOCK_LOW, List.of("contact", chatJid),
            Wa.SyncdMutation.SyncdOperation.REMOVE,
            baseValue().setContactAction(Wa.SyncActionValue.ContactAction.newBuilder()).build());
    }

    public static Pending editLabel(String labelId, String name, int color, boolean deleted) {
        return new Pending(PatchName.REGULAR, List.of("label_edit", labelId),
            deleted ? Wa.SyncdMutation.SyncdOperation.REMOVE : Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setLabelEditAction(Wa.SyncActionValue.LabelEditAction.newBuilder()
                .setName(name == null ? "" : name)
                .setColor(color)
                .setDeleted(deleted)
                .setIsActive(!deleted)).build());
    }

    public static Pending labelChat(String labelId, String chatJid, boolean labeled) {
        return new Pending(PatchName.REGULAR, List.of("label_jid", labelId, chatJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setLabelAssociationAction(
                Wa.SyncActionValue.LabelAssociationAction.newBuilder()
                    .setLabeled(labeled)).build());
    }

    /**
     * Status-audience privacy mutation. {@code mode} accepts contacts,
     * whitelist/allowlist, or blacklist/denylist; the user list is a complete
     * replacement for allow/deny modes.
     */
    public static Pending statusPrivacy(String mode, List<String> userJids) {
        String normalized = mode == null ? "" : mode.trim().toLowerCase();
        Wa.SyncActionValue.StatusPrivacyAction.StatusDistributionMode distribution =
            switch (normalized) {
                case "contacts", "contact" ->
                    Wa.SyncActionValue.StatusPrivacyAction.StatusDistributionMode.CONTACTS;
                case "whitelist", "allowlist", "allow_list", "only_share_with" ->
                    Wa.SyncActionValue.StatusPrivacyAction.StatusDistributionMode.ALLOW_LIST;
                case "blacklist", "denylist", "deny_list", "contacts_except" ->
                    Wa.SyncActionValue.StatusPrivacyAction.StatusDistributionMode.DENY_LIST;
                case "close_friends", "closefriends" ->
                    Wa.SyncActionValue.StatusPrivacyAction.StatusDistributionMode.CLOSE_FRIENDS;
                default -> throw new IllegalArgumentException(
                    "status privacy mode must be contacts, whitelist, blacklist, or close_friends: " + mode);
            };
        Wa.SyncActionValue.StatusPrivacyAction.Builder action =
            Wa.SyncActionValue.StatusPrivacyAction.newBuilder().setMode(distribution);
        if (userJids != null) {
            for (String jid : userJids) {
                if (jid != null && !jid.isBlank()) action.addUserJid(jid.trim());
            }
        }
        return new Pending(PatchName.REGULAR_HIGH, List.of("status_privacy"),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setStatusPrivacy(action).build());
    }

    /**
     * Business quick reply template. Index is {@code ["quick_reply", id]}
     * in the {@code regular} collection (zapo appstate schema QuickReply).
     */
    public static Pending quickReply(String id, String shortcut, String message,
                                     List<String> keywords, int count) {
        Wa.SyncActionValue.QuickReplyAction.Builder action =
            Wa.SyncActionValue.QuickReplyAction.newBuilder()
                .setShortcut(shortcut == null ? "" : shortcut)
                .setMessage(message == null ? "" : message)
                .setCount(Math.max(0, count))
                .setDeleted(false);
        if (keywords != null) {
            for (String keyword : keywords) {
                if (keyword != null && !keyword.isBlank()) action.addKeywords(keyword.trim());
            }
        }
        return new Pending(PatchName.REGULAR, List.of("quick_reply", id),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setQuickReplyAction(action).build());
    }

    /** Deletes a business quick reply template by id. */
    public static Pending deleteQuickReply(String id) {
        return new Pending(PatchName.REGULAR, List.of("quick_reply", id),
            Wa.SyncdMutation.SyncdOperation.REMOVE,
            baseValue().setQuickReplyAction(Wa.SyncActionValue.QuickReplyAction.newBuilder()
                .setDeleted(true)).build());
    }

    /**
     * SMB chat assignment to a device/agent. Index is
     * {@code ["agentChatAssignment", chatJid]} in {@code regular};
     * a null/blank agent id unassigns.
     */
    public static Pending chatAssignment(String chatJid, String deviceAgentId) {
        boolean unassign = deviceAgentId == null || deviceAgentId.isBlank();
        Wa.SyncActionValue.ChatAssignmentAction.Builder action =
            Wa.SyncActionValue.ChatAssignmentAction.newBuilder();
        if (!unassign) action.setDeviceAgentID(deviceAgentId.trim());
        return new Pending(PatchName.REGULAR, List.of("agentChatAssignment", chatJid),
            unassign ? Wa.SyncdMutation.SyncdOperation.REMOVE
                     : Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setChatAssignment(action).build());
    }

    /**
     * SMB device agent registration. Index is {@code ["deviceAgent", agentId]}
     * in {@code regular}; soft-deleted agents stay listed.
     */
    public static Pending deviceAgent(String agentId, String name, int deviceId,
                                      boolean deleted) {
        Wa.SyncActionValue.AgentAction.Builder action =
            Wa.SyncActionValue.AgentAction.newBuilder()
                .setDeviceID(deviceId)
                .setIsDeleted(deleted);
        if (name != null) action.setName(name);
        return new Pending(PatchName.REGULAR, List.of("deviceAgent", agentId),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setAgentAction(action).build());
    }

    /** Marks an assigned chat opened/closed for the given agent. */
    public static Pending chatAssignmentOpened(String chatJid, String agentId, boolean opened) {
        return new Pending(PatchName.REGULAR,
            List.of("agentChatAssignmentOpenedStatus", chatJid,
                agentId == null ? "" : agentId),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setChatAssignmentOpenedStatus(
                Wa.SyncActionValue.ChatAssignmentOpenedStatusAction.newBuilder()
                    .setChatOpened(opened)).build());
    }

    public static Pending labelMessage(String labelId, String chatJid, String messageId,
                                       boolean fromMe, String participantJid, boolean labeled) {
        return new Pending(PatchName.REGULAR,
            List.of("label_message", labelId, chatJid, messageId,
                fromMe ? "1" : "0", participantJid == null ? "0" : participantJid),
            Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setLabelAssociationAction(
                Wa.SyncActionValue.LabelAssociationAction.newBuilder()
                    .setLabeled(labeled)).build());
    }

    public static Pending broadcastList(String listJid, String name,
                                        List<String> recipients, boolean deleted) {
        Wa.SyncActionValue.BusinessBroadcastListAction.Builder action =
            Wa.SyncActionValue.BusinessBroadcastListAction.newBuilder()
                .setDeleted(deleted);
        if (name != null) action.setListName(name);
        if (recipients != null) {
            for (String recipient : recipients) {
                if (recipient == null || recipient.isBlank()) continue;
                Wa.SyncActionValue.BroadcastListParticipant.Builder participant =
                    Wa.SyncActionValue.BroadcastListParticipant.newBuilder();
                if (recipient.endsWith("@lid")) participant.setLidJid(recipient);
                else participant.setPnJid(recipient);
                action.addParticipants(participant.build());
            }
        }
        return new Pending(PatchName.REGULAR,
            List.of("business_broadcast_list", listJid),
            deleted ? Wa.SyncdMutation.SyncdOperation.REMOVE
                    : Wa.SyncdMutation.SyncdOperation.SET,
            baseValue().setBusinessBroadcastListAction(action).build());
    }
}
