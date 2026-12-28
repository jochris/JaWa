package id.jawa.feature.messaging;

import java.util.ArrayList;
import java.util.List;

public final class BroadcastLists {

    private BroadcastLists() {}

    public record BroadcastList(String listJid, String name,
                                List<String> recipients) {}

    public static String newListJid() {
        return System.currentTimeMillis() + "@broadcast";
    }

    public static String normalizeListJid(String listJid) {
        if (listJid == null || listJid.isBlank()) return newListJid();
        String value = listJid.trim();
        if (value.endsWith("@broadcast")) {
            if ("status@broadcast".equals(value)) {
                throw new IllegalArgumentException(
                    "status@broadcast is not a broadcast list");
            }
            return value;
        }
        if (value.contains("@")) {
            throw new IllegalArgumentException(
                "broadcast list JID must end with @broadcast");
        }
        return value + "@broadcast";
    }

    public static List<String> normalizeRecipients(List<String> recipients) {
        if (recipients == null || recipients.isEmpty()) {
            throw new IllegalArgumentException(
                "broadcast list requires at least one recipient");
        }
        if (recipients.size() > 1024) {
            throw new IllegalArgumentException(
                "broadcast list allows at most 1024 recipients");
        }
        List<String> out = new ArrayList<>();
        for (String recipient : recipients) {
            if (recipient == null || recipient.isBlank()) continue;
            String value = recipient.trim();
            if (!value.contains("@")) value = value + "@s.whatsapp.net";
            if (!value.endsWith("@s.whatsapp.net") && !value.endsWith("@lid")) {
                throw new IllegalArgumentException(
                    "broadcast recipient must be a user JID: " + recipient);
            }
            String user = value.substring(0, value.indexOf('@'));
            int device = user.indexOf(':');
            if (device >= 0) {
                value = user.substring(0, device)
                    + value.substring(value.indexOf('@'));
            }
            if (!out.contains(value)) out.add(value);
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(
                "broadcast list requires at least one recipient");
        }
        return List.copyOf(out);
    }
}
