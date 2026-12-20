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
}
