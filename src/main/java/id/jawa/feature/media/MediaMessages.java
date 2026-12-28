package id.jawa.feature.media;

import com.google.protobuf.ByteString;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Builders for associated media, albums, HD dual uploads, and sticker packs. */
public final class MediaMessages {

    private MediaMessages() {}

    public record AlbumItem(byte[] bytes, String mimetype, String caption,
                            boolean video, int seconds, int width, int height) {
        public static AlbumItem image(byte[] bytes, String mimetype, String caption) {
            return new AlbumItem(bytes, mimetype, caption, false, 0, 0, 0);
        }
        public static AlbumItem video(byte[] bytes, String mimetype, String caption,
                                      int seconds, int width, int height) {
            return new AlbumItem(bytes, mimetype, caption, true, seconds, width, height);
        }
    }

    public record StickerPackItem(byte[] webpBytes, List<String> emojis,
                                  String accessibilityLabel, boolean animated) {
        public StickerPackItem(byte[] webpBytes, List<String> emojis) {
            this(webpBytes, emojis, null, isAnimatedWebp(webpBytes));
        }
    }

    public record StickerPack(String packId, String name, String publisher,
                              String description, byte[] coverPng,
                              List<StickerPackItem> stickers, String caption) {}

    public static Wa.Message album(int imageCount, int videoCount) {
        if (imageCount < 0 || videoCount < 0 || imageCount + videoCount < 2) {
            throw new IllegalArgumentException("album requires at least two media items");
        }
        return Wa.Message.newBuilder().setAlbumMessage(
            Wa.Message.AlbumMessage.newBuilder()
                .setExpectedImageCount(imageCount)
                .setExpectedVideoCount(videoCount)).build();
    }

    public static Wa.Message associatedChild(Wa.Message child, String chatJid,
                                             String parentMsgId, String parentSenderJid,
                                             boolean parentFromMe,
                                             Wa.MessageAssociation.AssociationType type,
                                             int messageIndex) {
        if (child == null || parentMsgId == null || parentMsgId.isBlank() || type == null) {
            throw new IllegalArgumentException("associated child requires child, parent id, and type");
        }
        Wa.MessageAssociation.Builder association = Wa.MessageAssociation.newBuilder()
            .setAssociationType(type)
            .setParentMessageKey(MessageEncoder.messageKey(
                chatJid, parentSenderJid, parentMsgId, parentFromMe));
        Wa.MessageContextInfo.Builder context = child.hasMessageContextInfo()
            ? child.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder();
        context.setMessageAssociation(association.build());
        Wa.Message inner = child.toBuilder().setMessageContextInfo(context.build()).build();
        boolean wrap = type == Wa.MessageAssociation.AssociationType.HD_IMAGE_DUAL_UPLOAD
            || type == Wa.MessageAssociation.AssociationType.HEVC_VIDEO_DUAL_UPLOAD
            || type == Wa.MessageAssociation.AssociationType.MOTION_PHOTO;
        if (!wrap) return inner;
        Wa.Message cleanInner = inner.toBuilder().clearMessageContextInfo().build();
        return Wa.Message.newBuilder()
            .setAssociatedChildMessage(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(cleanInner))
            .setMessageContextInfo(context.build())
            .build();
    }

    public static Wa.MessageAssociation associationOf(Wa.Message message) {
        if (message == null) return null;
        if (message.hasMessageContextInfo()
                && message.getMessageContextInfo().hasMessageAssociation()) {
            return message.getMessageContextInfo().getMessageAssociation();
        }
        Wa.Message inner = unwrapAssociated(message);
        if (inner != message && inner.hasMessageContextInfo()
                && inner.getMessageContextInfo().hasMessageAssociation()) {
            return inner.getMessageContextInfo().getMessageAssociation();
        }
        return null;
    }

    public static Wa.Message unwrapAssociated(Wa.Message message) {
        if (message != null && message.hasAssociatedChildMessage()
                && message.getAssociatedChildMessage().hasMessage()) {
            return message.getAssociatedChildMessage().getMessage();
        }
        if (message != null && message.hasAudioStickerMessage()
                && message.getAudioStickerMessage().hasMessage()) {
            return message.getAudioStickerMessage().getMessage();
        }
        return message;
    }

    public record StickerMetadata(String packId, String packName,
                                  String publisher, List<String> emojis) {}

    public static byte[] stickerExifPayload(StickerMetadata metadata) {
        if (metadata == null) {
            throw new IllegalArgumentException("sticker metadata is required");
        }
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        first = appendJsonField(json, first, "sticker-pack-id", metadata.packId());
        first = appendJsonField(json, first, "sticker-pack-name", metadata.packName());
        first = appendJsonField(json, first, "sticker-pack-publisher",
            metadata.publisher());
        if (metadata.emojis() != null && !metadata.emojis().isEmpty()) {
            if (!first) json.append(',');
            json.append("\"emojis\":[");
            for (int i = 0; i < metadata.emojis().size(); i++) {
                if (i > 0) json.append(',');
                json.append('"').append(escapeJson(metadata.emojis().get(i)))
                    .append('"');
            }
            json.append(']');
        }
        json.append('}');
        byte[] jsonBytes = json.toString()
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {
            0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
            0x01, 0x00, 0x41, 0x57, 0x07, 0x00});
        out.write(jsonBytes.length & 0xFF);
        out.write((jsonBytes.length >> 8) & 0xFF);
        out.write((jsonBytes.length >> 16) & 0xFF);
        out.write((jsonBytes.length >> 24) & 0xFF);
        out.writeBytes(new byte[] {0x16, 0x00, 0x00, 0x00});
        out.writeBytes(jsonBytes);
        return out.toByteArray();
    }

    public static byte[] withStickerMetadata(byte[] webpBytes,
                                             StickerMetadata metadata) {
        validateWebp(webpBytes);
        byte[] exif = stickerExifPayload(metadata);
        List<byte[]> chunks = new ArrayList<>();
        boolean hasVp8x = false;
        int offset = 12;
        while (offset + 8 <= webpBytes.length) {
            String type = new String(webpBytes, offset, 4,
                java.nio.charset.StandardCharsets.US_ASCII);
            int size = littleEndianInt(webpBytes, offset + 4);
            int chunkLength = 8 + size + (size % 2);
            if (size < 0 || offset + chunkLength > webpBytes.length) {
                throw new IllegalArgumentException("invalid WebP chunk " + type);
            }
            if (!"EXIF".equals(type)) {
                byte[] chunk = java.util.Arrays.copyOfRange(
                    webpBytes, offset, offset + chunkLength);
                if ("VP8X".equals(type)) {
                    hasVp8x = true;
                    chunk[8] = (byte) (chunk[8] | 0x08);
                }
                chunks.add(chunk);
            }
            offset += chunkLength;
        }
        if (!hasVp8x) {
            throw new IllegalArgumentException(
                "sticker WebP must use the extended VP8X format for EXIF metadata");
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(new byte[] {'W', 'E', 'B', 'P'});
        for (byte[] chunk : chunks) body.writeBytes(chunk);
        body.writeBytes(new byte[] {'E', 'X', 'I', 'F'});
        body.write(exif.length & 0xFF);
        body.write((exif.length >> 8) & 0xFF);
        body.write((exif.length >> 16) & 0xFF);
        body.write((exif.length >> 24) & 0xFF);
        body.writeBytes(exif);
        if (exif.length % 2 == 1) body.write(0);
        byte[] bodyBytes = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {'R', 'I', 'F', 'F'});
        out.write(bodyBytes.length & 0xFF);
        out.write((bodyBytes.length >> 8) & 0xFF);
        out.write((bodyBytes.length >> 16) & 0xFF);
        out.write((bodyBytes.length >> 24) & 0xFF);
        out.writeBytes(bodyBytes);
        return out.toByteArray();
    }

    public static StickerMetadata stickerMetadataOf(byte[] webpBytes) {
        validateWebp(webpBytes);
        int offset = 12;
        while (offset + 8 <= webpBytes.length) {
            String type = new String(webpBytes, offset, 4,
                java.nio.charset.StandardCharsets.US_ASCII);
            int size = littleEndianInt(webpBytes, offset + 4);
            int chunkLength = 8 + size + (size % 2);
            if (size < 0 || offset + chunkLength > webpBytes.length) return null;
            if ("EXIF".equals(type)) {
                String payload = new String(webpBytes, offset + 8, size,
                    java.nio.charset.StandardCharsets.UTF_8);
                int jsonStart = payload.indexOf('{');
                int jsonEnd = payload.lastIndexOf('}');
                if (jsonStart < 0 || jsonEnd < jsonStart) return null;
                String json = payload.substring(jsonStart, jsonEnd + 1);
                return new StickerMetadata(
                    jsonField(json, "sticker-pack-id"),
                    jsonField(json, "sticker-pack-name"),
                    jsonField(json, "sticker-pack-publisher"),
                    jsonArrayField(json, "emojis"));
            }
            offset += chunkLength;
        }
        return null;
    }

    private static void validateWebp(byte[] bytes) {
        if (bytes == null || bytes.length < 21
                || !"RIFF".equals(new String(bytes, 0, 4,
                    java.nio.charset.StandardCharsets.US_ASCII))
                || !"WEBP".equals(new String(bytes, 8, 4,
                    java.nio.charset.StandardCharsets.US_ASCII))) {
            throw new IllegalArgumentException("valid WebP bytes are required");
        }
    }

    private static int littleEndianInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF)
            | ((bytes[offset + 1] & 0xFF) << 8)
            | ((bytes[offset + 2] & 0xFF) << 16)
            | ((bytes[offset + 3] & 0xFF) << 24);
    }

    private static boolean appendJsonField(StringBuilder json, boolean first,
                                           String key, String value) {
        if (value == null || value.isBlank()) return first;
        if (!first) json.append(',');
        json.append('"').append(key).append("\":\"")
            .append(escapeJson(value)).append('"');
        return false;
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String jsonField(String json, String key) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
            "\"" + java.util.regex.Pattern.quote(key)
                + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        return matcher.find()
            ? matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\")
            : null;
    }

    private static List<String> jsonArrayField(String json, String key) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
            "\"" + java.util.regex.Pattern.quote(key)
                + "\"\\s*:\\s*\\[([^]]*)]").matcher(json);
        if (!matcher.find()) return List.of();
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher values = java.util.regex.Pattern.compile(
            "\"((?:\\\\.|[^\"\\\\])*)\"").matcher(matcher.group(1));
        while (values.find()) out.add(values.group(1));
        return List.copyOf(out);
    }

    public static boolean isAnimatedWebp(byte[] bytes) {
        if (bytes == null || bytes.length < 21) return false;
        String riff = new String(bytes, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
        String webp = new String(bytes, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
        if (!"RIFF".equals(riff) || !"WEBP".equals(webp)) return false;
        String chunk = new String(bytes, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return "ANIM".equals(chunk) || "ANMF".equals(chunk)
            || ("VP8X".equals(chunk) && (bytes[20] & 0x02) != 0);
    }

    public static void validateStickerPack(StickerPack pack) {
        if (pack == null || pack.stickers() == null
                || pack.stickers().isEmpty() || pack.stickers().size() > 60) {
            throw new IllegalArgumentException("sticker pack requires 1 to 60 stickers");
        }
        if (pack.coverPng() == null || pack.coverPng().length == 0) {
            throw new IllegalArgumentException("sticker pack requires a PNG cover");
        }
        if (pack.packId() != null && !pack.packId().matches("[A-Za-z0-9._-]{1,128}")) {
            throw new IllegalArgumentException("invalid sticker pack id");
        }
        int emojis = 0;
        for (StickerPackItem item : pack.stickers()) {
            if (item.webpBytes() == null || item.webpBytes().length == 0
                    || item.webpBytes().length > 1024 * 1024) {
                throw new IllegalArgumentException("each sticker must be 1 byte to 1 MB");
            }
            if (item.emojis() != null) emojis += item.emojis().size();
        }
        if (emojis > 180) {
            throw new IllegalArgumentException("sticker pack allows at most 180 emojis");
        }
    }

    public static List<String> stickerFileNames(StickerPack pack) {
        List<String> names = new ArrayList<>();
        for (StickerPackItem item : pack.stickers()) {
            String hash = java.util.Base64.getEncoder()
                .encodeToString(id.jawa.protocol.crypto.Sha256.hash(item.webpBytes()))
                .replace('/', '-');
            names.add(hash + ".webp");
        }
        return names;
    }

    public static byte[] stickerPackArchive(StickerPack pack) {
        validateStickerPack(pack);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                List<String> names = stickerFileNames(pack);
                for (int i = 0; i < names.size(); i++) {
                    byte[] data = pack.stickers().get(i).webpBytes();
                    ZipEntry entry = new ZipEntry(names.get(i));
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(data.length);
                    entry.setCompressedSize(data.length);
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    crc.update(data);
                    entry.setCrc(crc.getValue());
                    zip.putNextEntry(entry);
                    zip.write(data);
                    zip.closeEntry();
                }
                String trayName = (pack.packId() == null || pack.packId().isBlank()
                    ? "tray" : pack.packId()) + ".png";
                ZipEntry tray = new ZipEntry(trayName);
                tray.setMethod(ZipEntry.STORED);
                tray.setSize(pack.coverPng().length);
                tray.setCompressedSize(pack.coverPng().length);
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                crc.update(pack.coverPng());
                tray.setCrc(crc.getValue());
                zip.putNextEntry(tray);
                zip.write(pack.coverPng());
                zip.closeEntry();
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("failed building sticker pack archive", e);
        }
    }

    public static Wa.Message stickerPackMessage(
            StickerPack pack, String packId, String url, String directPath,
            byte[] mediaKey, byte[] fileSha256, byte[] fileEncSha256,
            long archiveLength, long archivePlainLength,
            String thumbnailDirectPath, byte[] thumbnailSha256,
            byte[] thumbnailEncSha256, int thumbnailWidth, int thumbnailHeight) {
        Wa.Message.StickerPackMessage.Builder b =
            Wa.Message.StickerPackMessage.newBuilder()
                .setStickerPackId(packId)
                .setName(pack.name() == null ? "Sticker Pack" : pack.name())
                .setPublisher(pack.publisher() == null ? "" : pack.publisher())
                .setFileLength(archivePlainLength)
                .setFileSha256(ByteString.copyFrom(fileSha256))
                .setStickerPackSize(archivePlainLength)
                .setTrayIconFileName(packId + ".png")
;
        if (directPath != null) b.setDirectPath(directPath);
        if (mediaKey != null) {
            b.setMediaKey(ByteString.copyFrom(mediaKey))
                .setFileEncSha256(ByteString.copyFrom(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        if (pack.description() != null) b.setPackDescription(pack.description());
        if (pack.caption() != null) b.setCaption(pack.caption());
        if (thumbnailDirectPath != null) {
            b.setThumbnailDirectPath(thumbnailDirectPath)
                .setThumbnailSha256(ByteString.copyFrom(thumbnailSha256))
                .setThumbnailEncSha256(ByteString.copyFrom(thumbnailEncSha256));
        }
        List<String> names = stickerFileNames(pack);
        for (int i = 0; i < names.size(); i++) {
            StickerPackItem item = pack.stickers().get(i);
            Wa.Message.StickerPackMessage.Sticker.Builder sticker =
                Wa.Message.StickerPackMessage.Sticker.newBuilder()
                    .setFileName(names.get(i))
                    .setIsAnimated(item.animated())
                    .setMimetype("image/webp");
            if (item.emojis() != null) sticker.addAllEmojis(item.emojis());
            if (item.accessibilityLabel() != null) {
                sticker.setAccessibilityLabel(item.accessibilityLabel());
            }
            b.addStickers(sticker.build());
        }
        return Wa.Message.newBuilder().setStickerPackMessage(b.build()).build();
    }

    public static Wa.Message stickerWithSound(Wa.Message stickerMessage,
                                              Wa.Message audioMessage) {
        if (stickerMessage == null || !stickerMessage.hasStickerMessage()
                || audioMessage == null || !audioMessage.hasAudioMessage()) {
            throw new IllegalArgumentException("sticker sound requires sticker and audio messages");
        }
        Wa.Message.StickerMessage sticker = stickerMessage.getStickerMessage().toBuilder()
            .setAudioMessage(audioMessage.getAudioMessage())
            .build();
        Wa.Message inner = Wa.Message.newBuilder().setStickerMessage(sticker).build();
        return Wa.Message.newBuilder()
            .setAudioStickerMessage(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(inner))
            .build();
    }
}
