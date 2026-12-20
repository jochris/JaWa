package id.jawa.domain.store;

import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.protocol.crypto.Bytes;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Key-value encoding shared by file-backed message-secret stores. */
final class MessageSecretKvCodec {
    private static final String PREFIX = "msgsecret.";

    private MessageSecretKvCodec() {}

    static boolean isMessageSecretKey(String key) {
        return key != null && key.startsWith(PREFIX);
    }

    static String key(MessageSecretRecord record) {
        return key(record.chatJid(), record.senderJid(), record.messageId());
    }

    static String key(String chatJid, String senderJid, String messageId) {
        return PREFIX + Bytes.toBase64Url(
            (chatJid + "\n" + senderJid + "\n" + messageId)
                .getBytes(StandardCharsets.UTF_8));
    }

    static List<MessageSecretRecord> records(Map<String, String> kv) {
        List<MessageSecretRecord> out = new ArrayList<>();
        kv.forEach((key, value) -> {
            if (!isMessageSecretKey(key)) return;
            try {
                String[] id = new String(
                    Bytes.fromBase64Url(key.substring(PREFIX.length())),
                    StandardCharsets.UTF_8).split("\n", -1);
                String[] parts = value.split("\\|", -1);
                if (id.length != 3 || parts.length != 5) return;
                List<String> options = new ArrayList<>();
                if (!parts[3].isEmpty()) {
                    for (String option : parts[3].split(",", -1)) {
                        options.add(new String(Bytes.fromBase64Url(option),
                            StandardCharsets.UTF_8));
                    }
                }
                out.add(new MessageSecretRecord(id[0], id[1], id[2],
                    Bytes.fromBase64(parts[0]), Long.parseLong(parts[1]),
                    parts[2].isEmpty() ? null : new String(
                        Bytes.fromBase64Url(parts[2]), StandardCharsets.UTF_8),
                    options, Integer.parseInt(parts[4])));
            } catch (RuntimeException ignored) {}
        });
        return out;
    }

    static void put(Map<String, String> kv, MessageSecretRecord record) {
        List<String> options = new ArrayList<>();
        for (String option : record.pollOptions()) {
            options.add(Bytes.toBase64Url(option.getBytes(StandardCharsets.UTF_8)));
        }
        kv.put(key(record), String.join("|",
            Bytes.toBase64(record.secret()),
            Long.toString(record.timestamp()),
            record.pollName() == null ? ""
                : Bytes.toBase64Url(record.pollName().getBytes(StandardCharsets.UTF_8)),
            String.join(",", options),
            Integer.toString(record.selectableOptionsCount())));
    }
}
