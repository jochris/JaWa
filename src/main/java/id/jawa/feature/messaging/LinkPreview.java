package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Sha256;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class LinkPreview {

    private LinkPreview() {}

    public record Preview(String url, String title, String description,
                          byte[] thumbnail, byte[] inlineThumbnail) {
        public Preview(String url, String title, String description, byte[] thumbnail) {
            this(url, title, description, thumbnail, null);
        }
    }

    public record HqThumbnail(String directPath, byte[] sha256, byte[] encSha256,
                              byte[] mediaKey, int width, int height, long timestamp) {}

    public static Wa.Message build(String text, Preview preview, HqThumbnail hq) {
        String body = text == null ? "" : text;
        if (preview.url() != null && !preview.url().isBlank()
                && !body.contains(preview.url())) {
            body = preview.url() + "\n" + body.strip();
        }
        Wa.Message.ExtendedTextMessage.Builder ext =
            Wa.Message.ExtendedTextMessage.newBuilder().setText(body);
        if (preview.url() != null && !preview.url().isBlank()) {
            ext.setMatchedText(preview.url())
                .setPreviewType(Wa.Message.ExtendedTextMessage.PreviewType.IMAGE);
        }
        if (preview.title() != null && !preview.title().isBlank()) {
            ext.setTitle(preview.title());
        }
        if (preview.description() != null && !preview.description().isBlank()) {
            ext.setDescription(preview.description());
        }
        byte[] inline = preview.inlineThumbnail();
        if ((inline == null || inline.length == 0) && preview.thumbnail() != null) {
            inline = smallInline(preview.thumbnail());
        }
        if (inline != null && inline.length > 0) {
            ext.setJpegThumbnail(ByteString.copyFrom(inline));
        }
        if (hq != null && hq.directPath() != null && !hq.directPath().isBlank()) {
            ext.setThumbnailDirectPath(hq.directPath())
                .setThumbnailSha256(ByteString.copyFrom(hq.sha256()))
                .setThumbnailEncSha256(ByteString.copyFrom(hq.encSha256()))
                .setMediaKey(ByteString.copyFrom(hq.mediaKey()))
                .setMediaKeyTimestamp(hq.timestamp());
            if (hq.width() > 0) ext.setThumbnailWidth(hq.width());
            if (hq.height() > 0) ext.setThumbnailHeight(hq.height());
        }
        return Wa.Message.newBuilder().setExtendedTextMessage(ext.build()).build();
    }

    public static byte[] smallInline(byte[] thumbnail) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(thumbnail));
            if (image == null) return thumbnail;
            int max = 256;
            double scale = Math.min(1.0,
                (double) max / Math.max(image.getWidth(), image.getHeight()));
            int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
            BufferedImage small = new BufferedImage(width, height,
                BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = small.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, null);
            graphics.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(stream);
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(0.7f);
                writer.write(null, new IIOImage(small, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (IOException | RuntimeException e) {
            return thumbnail;
        }
    }

    public static int[] dimensions(byte[] thumbnail) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(thumbnail));
            if (image != null) return new int[]{image.getWidth(), image.getHeight()};
        } catch (IOException | RuntimeException ignored) {
        }
        return new int[]{0, 0};
    }

    public static String cacheKey(byte[] thumbnail) {
        return HexFormat.of().formatHex(Sha256.hash(thumbnail));
    }

    public static final class Cache {
        private final Path file;
        private final Map<String, HqThumbnail> memory = new ConcurrentHashMap<>();

        public Cache(Path file) {
            this.file = file;
            load();
        }

        public HqThumbnail get(String key) {
            return memory.get(key);
        }

        public void put(String key, HqThumbnail hq) {
            memory.put(key, hq);
            save();
        }

        private void load() {
            if (file == null || !Files.isRegularFile(file)) return;
            Properties properties = new Properties();
            try (var input = Files.newInputStream(file)) {
                properties.load(input);
            } catch (IOException e) {
                return;
            }
            for (String name : properties.stringPropertyNames()) {
                int dot = name.lastIndexOf('.');
                if (dot <= 0) continue;
                String key = name.substring(0, dot);
                if (memory.containsKey(key)) continue;
                try {
                    String prefix = key + ".";
                    HqThumbnail hq = new HqThumbnail(
                        properties.getProperty(prefix + "directPath"),
                        decode(properties.getProperty(prefix + "sha256")),
                        decode(properties.getProperty(prefix + "encSha256")),
                        decode(properties.getProperty(prefix + "mediaKey")),
                        Integer.parseInt(properties.getProperty(prefix + "width", "0")),
                        Integer.parseInt(properties.getProperty(prefix + "height", "0")),
                        Long.parseLong(properties.getProperty(prefix + "timestamp", "0")));
                    if (hq.directPath() != null && hq.sha256() != null
                            && hq.encSha256() != null && hq.mediaKey() != null) {
                        memory.put(key, hq);
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }

        private void save() {
            if (file == null) return;
            Properties properties = new Properties();
            memory.forEach((key, hq) -> {
                String prefix = key + ".";
                properties.setProperty(prefix + "directPath", hq.directPath());
                properties.setProperty(prefix + "sha256", encode(hq.sha256()));
                properties.setProperty(prefix + "encSha256", encode(hq.encSha256()));
                properties.setProperty(prefix + "mediaKey", encode(hq.mediaKey()));
                properties.setProperty(prefix + "width", String.valueOf(hq.width()));
                properties.setProperty(prefix + "height", String.valueOf(hq.height()));
                properties.setProperty(prefix + "timestamp", String.valueOf(hq.timestamp()));
            });
            try {
                if (file.getParent() != null) Files.createDirectories(file.getParent());
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                try (var output = Files.newOutputStream(temp)) {
                    properties.store(output, null);
                }
                try {
                    Files.setPosixFilePermissions(temp, Set.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE));
                } catch (IOException | UnsupportedOperationException ignored) {
                }
                Files.move(temp, file,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            }
        }

        private static String encode(byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }

        private static byte[] decode(String value) {
            if (value == null || value.isBlank()) return null;
            return Base64.getDecoder().decode(value.getBytes(StandardCharsets.UTF_8));
        }
    }
}
