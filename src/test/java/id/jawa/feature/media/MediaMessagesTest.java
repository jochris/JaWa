package id.jawa.feature.media;

import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.newsletter.NewsletterStanzas;
import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaMessagesTest {

    @Test
    void albumChildIsUnwrappedWithAssociation() {
        Wa.Message child = Wa.Message.newBuilder()
            .setImageMessage(Wa.Message.ImageMessage.newBuilder().setUrl("u"))
            .build();
        Wa.Message albumChild = MediaMessages.associatedChild(child,
            "123@s.whatsapp.net", "PARENT", "123@s.whatsapp.net", true,
            Wa.MessageAssociation.AssociationType.MEDIA_ALBUM, 0);
        assertThat(albumChild.hasAssociatedChildMessage()).isFalse();
        assertThat(MediaMessages.associationOf(albumChild).getAssociationType())
            .isEqualTo(Wa.MessageAssociation.AssociationType.MEDIA_ALBUM);
        assertThat(MediaMessages.associationOf(albumChild).hasMessageIndex()).isFalse();
        assertThat(GroupSender.getMediaTypeFromMessage(MediaMessages.album(2, 1)))
            .isEqualTo("collection");
    }

    @Test
    void hdImageChildIsWrappedButHdVideoIsNot() {
        Wa.Message image = Wa.Message.newBuilder()
            .setImageMessage(Wa.Message.ImageMessage.newBuilder()).build();
        Wa.Message hdImage = MediaMessages.associatedChild(image,
            "1@s.whatsapp.net", "P", "1@s.whatsapp.net", true,
            Wa.MessageAssociation.AssociationType.HD_IMAGE_DUAL_UPLOAD, 0);
        assertThat(hdImage.hasAssociatedChildMessage()).isTrue();
        assertThat(hdImage.getAssociatedChildMessage().getMessage()
            .hasMessageContextInfo()).isFalse();

        Wa.Message video = Wa.Message.newBuilder()
            .setVideoMessage(Wa.Message.VideoMessage.newBuilder()).build();
        Wa.Message hdVideo = MediaMessages.associatedChild(video,
            "1@s.whatsapp.net", "P", "1@s.whatsapp.net", true,
            Wa.MessageAssociation.AssociationType.HD_VIDEO_DUAL_UPLOAD, 0);
        assertThat(hdVideo.hasAssociatedChildMessage()).isFalse();
    }

    @Test
    void stickerPackArchiveIsStoredZipWithTray() throws Exception {
        var pack = new MediaMessages.StickerPack("pack-1", "Pack", "Nathan",
            "Desc", new byte[]{1, 2, 3},
            List.of(new MediaMessages.StickerPackItem(
                new byte[]{4, 5, 6}, List.of("🔥"))), null);
        byte[] archive = MediaMessages.stickerPackArchive(pack);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            var first = zip.getNextEntry();
            assertThat(first.getMethod()).isEqualTo(java.util.zip.ZipEntry.STORED);
            assertThat(first.getName()).endsWith(".webp");
            var tray = zip.getNextEntry();
            assertThat(tray.getName()).isEqualTo("pack-1.png");
        }
        Wa.Message msg = MediaMessages.stickerPackMessage(pack, "pack-1",
            "u", "/d", new byte[32], new byte[32], new byte[32],
            archive.length + 10, archive.length, "/thumb",
            new byte[32], new byte[32], 96, 96);
        assertThat(msg.getStickerPackMessage().getFileLength()).isEqualTo(archive.length);
        assertThat(GroupSender.getMediaTypeFromMessage(msg)).isEqualTo("sticker_pack");
        assertThat(NewsletterStanzas.mediaTypeOf(msg)).isEqualTo("sticker_pack");
    }

    @Test
    void stickerPackValidationRejectsTooManyEmojis() {
        var item = new MediaMessages.StickerPackItem(
            new byte[]{1}, java.util.Collections.nCopies(181, "x"));
        var pack = new MediaMessages.StickerPack(null, "P", "N", null,
            new byte[]{1}, List.of(item), null);
        assertThatThrownBy(() -> MediaMessages.validateStickerPack(pack))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void stickerWithSoundWrapsNestedAudio() {
        Wa.Message sticker = Wa.Message.newBuilder()
            .setStickerMessage(Wa.Message.StickerMessage.newBuilder()).build();
        Wa.Message audio = Wa.Message.newBuilder()
            .setAudioMessage(Wa.Message.AudioMessage.newBuilder()).build();
        Wa.Message msg = MediaMessages.stickerWithSound(sticker, audio);
        assertThat(msg.hasAudioStickerMessage()).isTrue();
        assertThat(MediaMessages.unwrapAssociated(msg).getStickerMessage()
            .hasAudioMessage()).isTrue();
        assertThat(GroupSender.getMediaTypeFromMessage(msg)).isEqualTo("sticker");
        assertThat(MediaDownloader.referenceOf(msg).type())
            .isEqualTo(MediaCrypto.MediaType.IMAGE);
    }

    @Test
    void newsletterMetaCombinesAssociation() {
        Wa.Message image = Wa.Message.newBuilder()
            .setImageMessage(Wa.Message.ImageMessage.newBuilder()).build();
        Wa.Message child = MediaMessages.associatedChild(image,
            "1@newsletter", "P", "1@newsletter", true,
            Wa.MessageAssociation.AssociationType.HD_IMAGE_DUAL_UPLOAD, 0);
        var node = NewsletterStanzas.messageNode("1@newsletter", "M", child, "handle");
        assertThat(node.child("meta").attr("message_association_type"))
            .isEqualTo("hd_image_dual_upload");
        assertThat(node.child("plaintext").attr("mediatype")).isEqualTo("image");
    }

    @Test
    void mediaRetryNotificationDecryptRoundTrip() throws Exception {
        byte[] mediaKey = new byte[32];
        java.util.Arrays.fill(mediaKey, (byte) 7);
        byte[] retryKey = id.jawa.protocol.crypto.Hkdf.derive(mediaKey, null,
            "WhatsApp Media Retry Notification".getBytes(
                java.nio.charset.StandardCharsets.UTF_8), 32);
        byte[] iv = new byte[12];
        Wa.MediaRetryNotification notification = Wa.MediaRetryNotification.newBuilder()
            .setStanzaId("MSG1")
            .setDirectPath("/fresh")
            .setResult(Wa.MediaRetryNotification.ResultType.SUCCESS)
            .build();
        byte[] ciphertext = id.jawa.protocol.crypto.AesGcm.encrypt(
            retryKey, iv, notification.toByteArray(),
            "MSG1".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Wa.MediaRetryNotification decoded =
            id.jawa.client.JaWaClient.decryptMediaRetryNotification(
                ciphertext, iv, "MSG1", mediaKey);
        assertThat(decoded.getDirectPath()).isEqualTo("/fresh");
    }

    @Test
    void stickerExifMetadataRoundTrip() {
        byte[] vp8x = new byte[10];
        vp8x[4] = (byte) 0xFF;
        vp8x[5] = 0x01;
        vp8x[7] = (byte) 0xFF;
        vp8x[8] = 0x01;
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        body.writeBytes(new byte[] {'W', 'E', 'B', 'P'});
        body.writeBytes(new byte[] {'V', 'P', '8', 'X', 10, 0, 0, 0});
        body.writeBytes(vp8x);
        body.writeBytes(new byte[] {'V', 'P', '8', 'L', 1, 0, 0, 0, 0x2F, 0});
        byte[] bodyBytes = body.toByteArray();
        java.io.ByteArrayOutputStream riff = new java.io.ByteArrayOutputStream();
        riff.writeBytes(new byte[] {'R', 'I', 'F', 'F'});
        riff.write(bodyBytes.length & 0xFF);
        riff.write((bodyBytes.length >> 8) & 0xFF);
        riff.write(0);
        riff.write(0);
        riff.writeBytes(bodyBytes);
        byte[] webp = riff.toByteArray();
        MediaMessages.StickerMetadata metadata =
            new MediaMessages.StickerMetadata(
                "pack-1", "Astralune", "Nathan", java.util.List.of("🔥", "😀"));
        byte[] tagged = MediaMessages.withStickerMetadata(webp, metadata);
        assertThat(tagged[20] & 0x08).isNotZero();
        MediaMessages.StickerMetadata parsed =
            MediaMessages.stickerMetadataOf(tagged);
        assertThat(parsed.packId()).isEqualTo("pack-1");
        assertThat(parsed.packName()).isEqualTo("Astralune");
        assertThat(parsed.publisher()).isEqualTo("Nathan");
        assertThat(parsed.emojis()).containsExactly("🔥", "😀");
        byte[] retagged = MediaMessages.withStickerMetadata(tagged,
            new MediaMessages.StickerMetadata("pack-2", "Baru", "Nathan",
                java.util.List.of()));
        assertThat(MediaMessages.stickerMetadataOf(retagged).packId())
            .isEqualTo("pack-2");
    }
}
