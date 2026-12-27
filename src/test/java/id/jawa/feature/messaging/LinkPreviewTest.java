package id.jawa.feature.messaging;

import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class LinkPreviewTest {

    @TempDir
    Path tempDir;

    private static byte[] jpeg(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height,
            BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", out);
        return out.toByteArray();
    }

    @Test
    void buildCarriesHqAndSmallInlineThumbnail() throws Exception {
        byte[] thumbnail = jpeg(1280, 720);
        LinkPreview.Preview preview = new LinkPreview.Preview(
            "https://github.com/jochris/JaWa", "JaWa", "Lightweight Java WhatsApp library",
            thumbnail);
        LinkPreview.HqThumbnail hq = new LinkPreview.HqThumbnail(
            "/v/t62.1234-24/thumb.enc", new byte[32], new byte[32], new byte[32],
            1280, 720, 1798370000L);
        Wa.Message message = LinkPreview.build("halo bro", preview, hq);
        Wa.Message.ExtendedTextMessage ext = message.getExtendedTextMessage();
        assertThat(ext.getText()).startsWith("https://github.com/jochris/JaWa\nhalo bro");
        assertThat(ext.getMatchedText()).isEqualTo("https://github.com/jochris/JaWa");
        assertThat(ext.getTitle()).isEqualTo("JaWa");
        assertThat(ext.getDescription()).isEqualTo("Lightweight Java WhatsApp library");
        assertThat(ext.getPreviewType())
            .isEqualTo(Wa.Message.ExtendedTextMessage.PreviewType.IMAGE);
        assertThat(ext.getThumbnailDirectPath()).isEqualTo("/v/t62.1234-24/thumb.enc");
        assertThat(ext.getThumbnailWidth()).isEqualTo(1280);
        assertThat(ext.getThumbnailHeight()).isEqualTo(720);
        assertThat(ext.getMediaKeyTimestamp()).isEqualTo(1798370000L);
        BufferedImage inline = ImageIO.read(
            new ByteArrayInputStream(ext.getJpegThumbnail().toByteArray()));
        assertThat(inline.getWidth()).isLessThanOrEqualTo(256);
        assertThat(inline.getHeight()).isLessThanOrEqualTo(256);
    }

    @Test
    void buildWithoutHqKeepsInlineFallback() throws Exception {
        LinkPreview.Preview preview = new LinkPreview.Preview(
            "https://example.com", "Example", "desc", jpeg(800, 800));
        Wa.Message.ExtendedTextMessage ext =
            LinkPreview.build("https://example.com tes", preview, null)
                .getExtendedTextMessage();
        assertThat(ext.getText()).isEqualTo("https://example.com tes");
        assertThat(ext.getThumbnailDirectPath()).isEmpty();
        assertThat(ext.getJpegThumbnail().size()).isPositive();
    }

    @Test
    void cacheRoundTripsThroughDisk() throws Exception {
        Path file = tempDir.resolve("link-preview-cache.properties");
        String key = LinkPreview.cacheKey(jpeg(64, 64));
        LinkPreview.HqThumbnail hq = new LinkPreview.HqThumbnail(
            "/thumb.enc", new byte[]{1, 2, 3}, new byte[]{4, 5, 6},
            new byte[]{7, 8, 9}, 64, 64, 1798370000L);
        new LinkPreview.Cache(file).put(key, hq);
        LinkPreview.HqThumbnail loaded = new LinkPreview.Cache(file).get(key);
        assertThat(loaded).isNotNull();
        assertThat(loaded.directPath()).isEqualTo("/thumb.enc");
        assertThat(loaded.sha256()).containsExactly(1, 2, 3);
        assertThat(loaded.mediaKey()).containsExactly(7, 8, 9);
        assertThat(loaded.width()).isEqualTo(64);
    }
}
