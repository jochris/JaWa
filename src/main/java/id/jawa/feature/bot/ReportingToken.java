package id.jawa.feature.bot;

import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.HmacSha256;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Reporting tokens ({@code <reporting><reporting_token v="2">}). Groups
 * containing Meta AI silently drop ordinary messages without one, so JaWa
 * stamps eligible outgoing messages by default.
 *
 * <p>Token = first 16 bytes of HMAC-SHA256(reportingSecret,
 * canonicalContent), where reportingSecret is HKDF(messageSecret, info =
 * {@code msgId || senderJid || chatJid || "Report Token"}) and the
 * canonical content is the message protobuf reduced to the reporting
 * field allowlist (ported from whatsmeow's reportingfields.json).</p>
 */
public final class ReportingToken {

    private ReportingToken() {}

    /** Whether a message should carry a reporting token. */
    public static boolean eligible(Wa.Message message) {
        if (message == null) return false;
        Wa.Message inner = RichMessage.unwrap(message);
        if (inner == null) return false;
        return !inner.hasReactionMessage()
            && !inner.hasEncReactionMessage()
            && !inner.hasEncEventResponseMessage()
            && !inner.hasPollUpdateMessage()
            && !inner.hasProtocolMessage()
            && !inner.hasSenderKeyDistributionMessage();
    }

    /** Builds the {@code <reporting>} stanza node for a stamped message. */
    public static BinaryNode node(Wa.Message message, String messageId,
                                  String senderJid, String chatJid) {
        byte[] token = token(message, messageId, senderJid, chatJid);
        if (token == null) return null;
        return new BinaryNode("reporting", Map.of(), List.of(
            new BinaryNode("reporting_token", Map.of("v", "2"), token)));
    }

    /** Raw 16-byte token, or null when the message has no secret. */
    public static byte[] token(Wa.Message message, String messageId,
                               String senderJid, String chatJid) {
        if (message == null || !message.hasMessageContextInfo()
                || !message.getMessageContextInfo().hasMessageSecret()) {
            return null;
        }
        byte[] secret = message.getMessageContextInfo()
            .getMessageSecret().toByteArray();
        if (secret.length != 32) return null;
        byte[] info = Bytes.concat(
            utf8(messageId), utf8(BotMessages.bare(senderJid)),
            utf8(BotMessages.bare(chatJid)), utf8("Report Token"));
        byte[] reportingSecret = Hkdf.derive(secret, new byte[0], info, 32);
        byte[] canonical = extractContent(message.toByteArray(), FIELDS);
        byte[] mac = HmacSha256.sign(reportingSecret, canonical);
        byte[] token = new byte[16];
        System.arraycopy(mac, 0, token, 0, 16);
        return token;
    }

    private static byte[] utf8(String value) {
        return (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
    }

    // ---- Canonical protobuf extraction ------------------------------------

    record Field(int number, boolean message, List<Field> subfields) {
        static Field of(int number) { return new Field(number, false, List.of()); }
        static Field msg(int number) { return new Field(number, true, List.of()); }
        static Field sub(int number, Field... subfields) {
            return new Field(number, false, List.of(subfields));
        }
    }

    private static List<Field> contextInfoFields() {
        return List.of(Field.of(21), Field.of(22));
    }

    private static Field withContext(int number, int... fields) {
        List<Field> subs = new ArrayList<>();
        for (int field : fields) {
            if (field == 17) {
                subs.add(new Field(17, false, contextInfoFields()));
            } else {
                subs.add(Field.of(field));
            }
        }
        return new Field(number, false, List.copyOf(subs));
    }

    /** Allowlist ported from whatsmeow reportingfields.json. */
    static final List<Field> FIELDS = List.of(
        Field.of(1),
        withContext(3, 2, 3, 8, 11, 17, 25),
        withContext(4, 1, 16, 17),
        withContext(5, 3, 4, 5, 16, 17),
        withContext(6, 1, 17, 30),
        withContext(7, 2, 7, 10, 17, 20),
        withContext(8, 2, 7, 9, 17, 21),
        withContext(9, 2, 6, 7, 13, 17, 20),
        Field.sub(12, Field.of(1), Field.of(2), Field.msg(14), Field.of(15)),
        withContext(18, 6, 16, 17),
        withContext(26, 4, 5, 8, 13, 17),
        Field.sub(28, Field.of(1), Field.of(2), Field.of(4), Field.of(5),
            Field.of(6), new Field(7, false, contextInfoFields())),
        Field.sub(37, Field.msg(1)),
        Field.sub(49, Field.of(2),
            Field.sub(3, Field.of(1), Field.of(2)),
            new Field(5, false, contextInfoFields()),
            Field.sub(8, Field.of(1), Field.of(2))),
        Field.sub(53, Field.msg(1)),
        Field.sub(55, Field.msg(1)),
        Field.sub(58, Field.msg(1)),
        Field.sub(59, Field.msg(1)),
        Field.sub(60, Field.of(2),
            Field.sub(3, Field.of(1), Field.of(2)),
            new Field(5, false, contextInfoFields()),
            Field.sub(8, Field.of(1), Field.of(2))),
        Field.sub(64, Field.of(2),
            Field.sub(3, Field.of(1), Field.of(2)),
            new Field(5, false, contextInfoFields()),
            Field.sub(8, Field.of(1), Field.of(2))),
        withContext(66, 2, 6, 7, 13, 17, 20),
        Field.sub(74, Field.msg(1)),
        Field.sub(87, Field.msg(1)),
        Field.sub(88, Field.of(1), Field.sub(2, Field.of(1)),
            new Field(3, false, contextInfoFields())),
        Field.sub(92, Field.msg(1)),
        Field.sub(93, Field.msg(1)),
        Field.sub(94, Field.msg(1)));

    record RawField(int number, byte[] bytes) {}

    static byte[] extractContent(byte[] data, List<Field> config) {
        List<RawField> fields = new ArrayList<>();
        int i = 0;
        while (i < data.length) {
            long[] tag = readVarint(data, i);
            if (tag == null) break;
            int fieldNum = (int) (tag[0] >> 3);
            int wireType = (int) (tag[0] & 0x7);
            int fieldStart = i;
            i += (int) tag[1];
            Field fieldConfig = null;
            for (Field candidate : config) {
                if (candidate.number() == fieldNum) {
                    fieldConfig = candidate;
                    break;
                }
            }
            int end = fieldEnd(data, i, wireType);
            if (end < 0) return new byte[0];
            if (fieldConfig != null) {
                if (wireType == 2
                        && (fieldConfig.message()
                            || !fieldConfig.subfields().isEmpty())) {
                    long[] length = readVarint(data, i);
                    int valueStart = i + (int) length[1];
                    byte[] sub = extractContent(
                        java.util.Arrays.copyOfRange(data, valueStart, end),
                        fieldConfig.subfields());
                    if (sub.length > 0) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        writeVarint(out, tag[0]);
                        writeVarint(out, sub.length);
                        out.writeBytes(sub);
                        fields.add(new RawField(fieldNum, out.toByteArray()));
                    }
                } else {
                    fields.add(new RawField(fieldNum,
                        java.util.Arrays.copyOfRange(data, fieldStart, end)));
                }
            }
            i = end;
        }
        fields.sort(Comparator.comparingInt(RawField::number));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (RawField field : fields) out.writeBytes(field.bytes());
        return out.toByteArray();
    }

    private static int fieldEnd(byte[] data, int offset, int wireType) {
        return switch (wireType) {
            case 0 -> {
                long[] value = readVarint(data, offset);
                yield value == null ? -1 : offset + (int) value[1];
            }
            case 1 -> offset + 8 <= data.length ? offset + 8 : -1;
            case 2 -> {
                long[] length = readVarint(data, offset);
                if (length == null) yield -1;
                long end = (long) offset + length[1] + length[0];
                yield end <= data.length ? (int) end : -1;
            }
            case 5 -> offset + 4 <= data.length ? offset + 4 : -1;
            default -> -1;
        };
    }

    private static long[] readVarint(byte[] data, int offset) {
        long value = 0;
        int shift = 0;
        int i = offset;
        while (i < data.length && shift < 64) {
            int b = data[i++] & 0xFF;
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return new long[]{value, i - offset};
            shift += 7;
        }
        return null;
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        long remaining = value;
        while (true) {
            int b = (int) (remaining & 0x7F);
            remaining >>>= 7;
            if (remaining == 0) {
                out.write(b);
                return;
            }
            out.write(b | 0x80);
        }
    }
}
