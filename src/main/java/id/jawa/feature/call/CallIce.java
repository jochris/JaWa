package id.jawa.feature.call;

import id.jawa.protocol.crypto.Bytes;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.zip.CRC32;

public final class CallIce {

    private static final int MAGIC = 0x2112a442;

    private CallIce() {}

    public record Credentials(String localUfrag, String localPwd,
                              String remoteUfrag, String remotePwd) {}

    public static Credentials credentials(CallMedia.Relay relay,
                                          CallMedia.Endpoint endpoint) {
        byte[] authToken = relay.authTokenFor(endpoint);
        if (authToken == null || authToken.length == 0) return null;
        if (relay.key() == null || relay.key().length == 0) return null;
        return new Credentials(randomToken(4), randomToken(16),
            Base64.getEncoder().encodeToString(authToken),
            new String(relay.key(), StandardCharsets.UTF_8));
    }

    public static byte[] bindingRequest(Credentials credentials, byte[] transactionId) {
        List<byte[]> attrs = new ArrayList<>();
        attrs.add(attribute(0x0006, (credentials.remoteUfrag() + ":"
            + credentials.localUfrag()).getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream priority = new ByteArrayOutputStream();
        write32(priority, 0x6e0001ff);
        attrs.add(attribute(0x0024, priority.toByteArray()));
        ByteArrayOutputStream tieBreaker = new ByteArrayOutputStream();
        tieBreaker.writeBytes(Bytes.random(8));
        attrs.add(attribute(0x8029, tieBreaker.toByteArray()));
        attrs.add(attribute(0x0025, new byte[0]));
        return build(0x0001, transactionId, attrs, credentials.remotePwd(), true);
    }

    public static byte[] bindingSuccess(Credentials credentials, byte[] transactionId) {
        return build(0x0101, transactionId, List.of(), credentials.localPwd(), true);
    }

    public static boolean isBindingRequest(byte[] packet) {
        return CallMedia.Stun.isStun(packet)
            && CallSctp.u16(packet, 0) == 0x0001;
    }

    public static boolean isBindingSuccess(byte[] packet, byte[] transactionId) {
        if (!CallMedia.Stun.isStun(packet)
                || CallSctp.u16(packet, 0) != 0x0101) return false;
        return transactionId == null
            || Arrays.equals(Arrays.copyOfRange(packet, 8, 20), transactionId);
    }

    public static boolean verifyIntegrity(byte[] packet, String password) {
        CallMedia.Stun.Message message = CallMedia.Stun.parse(packet);
        if (message == null || password == null) return false;
        byte[] mi = message.attribute(0x0008);
        if (mi == null || mi.length != 20) return false;
        int offset = findAttribute(packet, 0x0008);
        if (offset < 0) return false;
        byte[] head = Arrays.copyOf(packet, offset);
        ByteBuffer.wrap(head).putShort(2, (short) (offset - 20 + 24));
        byte[] expected = hmacSha1(password.getBytes(StandardCharsets.UTF_8), head);
        return MessageDigest.isEqual(expected, mi);
    }

    private static int findAttribute(byte[] packet, int wanted) {
        int length = CallSctp.u16(packet, 2);
        int pos = 20;
        int end = Math.min(packet.length, 20 + length);
        while (pos + 4 <= end) {
            int type = CallSctp.u16(packet, pos);
            int attrLength = CallSctp.u16(packet, pos + 2);
            if (type == wanted) return pos;
            pos += 4 + attrLength + ((4 - attrLength % 4) % 4);
        }
        return -1;
    }

    private static byte[] build(int type, byte[] transactionId,
                                List<byte[]> attrs, String password,
                                boolean fingerprint) {
        int length = attrs.stream().mapToInt(a -> a.length).sum() + 24;
        if (fingerprint) length += 8;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write16(out, type);
        write16(out, length);
        write32(out, MAGIC);
        out.writeBytes(transactionId);
        for (byte[] attr : attrs) out.writeBytes(attr);
        byte[] head = out.toByteArray();
        ByteBuffer.wrap(head).putShort(2, (short) (head.length - 20 + 24));
        byte[] mi = hmacSha1(password.getBytes(StandardCharsets.UTF_8), head);
        out.writeBytes(attribute(0x0008, mi));
        if (fingerprint) {
            CRC32 crc = new CRC32();
            crc.update(out.toByteArray());
            ByteArrayOutputStream value = new ByteArrayOutputStream();
            write32(value, (int) (crc.getValue() ^ 0x5354554eL));
            out.writeBytes(attribute(0x8028, value.toByteArray()));
        }
        return out.toByteArray();
    }

    private static byte[] attribute(int type, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write16(out, type);
        write16(out, value.length);
        out.writeBytes(value);
        int pad = (4 - value.length % 4) % 4;
        for (int i = 0; i < pad; i++) out.write(0);
        return out.toByteArray();
    }

    private static String randomToken(int bytes) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(Bytes.random(bytes));
    }

    private static byte[] hmacSha1(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write16(ByteArrayOutputStream out, int value) {
        CallSctp.write16(out, value);
    }

    private static void write32(ByteArrayOutputStream out, int value) {
        CallSctp.write32(out, value);
    }
}
