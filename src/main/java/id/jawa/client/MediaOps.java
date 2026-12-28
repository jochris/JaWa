package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.media.MediaConn;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.media.MediaDownloader;
import id.jawa.feature.media.MediaMessages;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.status.StatusMessages;
import id.jawa.feature.signal.PreKeyManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.Hkdf;
import org.whispersystems.libsignal.InvalidKeyException;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.ecc.ECKeyPair;
import org.whispersystems.libsignal.state.PreKeyRecord;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

final class MediaOps {

    static final Executor VIRTUAL = task -> Thread.ofVirtual().start(task);

    private final JaWaClient c;

    MediaOps(JaWaClient c) {
        this.c = c;
    }

    CompletableFuture<byte[]> downloadExternalAppStateBlob(
            Wa.ExternalBlobReference ref) {
        return downloadMedia(null, ref.getDirectPath(),
            ref.getMediaKey().toByteArray(),
            ref.getFileEncSha256().toByteArray(),
            MediaCrypto.MediaType.APP_STATE);
    }

    /** Posts a media Status using the whitelist privacy audience. */
    public CompletableFuture<String> sendStatusMedia(Wa.Message mediaMsg) {
        return c.privacyOps.sendStatusWithPrivacyAudience(mediaMsg);
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, List<String> audienceJids) {
        return c.profileOps.sendStatus(mediaMsg,
            StatusMessages.StatusSendOptions.audience(audienceJids));
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, StatusMessages.StatusSendOptions options) {
        return c.profileOps.sendStatus(mediaMsg, options);
    }

    public byte[] downloadMedia(Wa.Message msg) {
        return MediaDownloader.download(msg);
    }

    public byte[] downloadMedia(MessageReceiver.Decoded target) {
        return MediaDownloader.download(target);
    }

    public CompletableFuture<byte[]> downloadMedia(
            String url,
            String directPath,
            byte[] mediaKey,
            byte[] fileEncSha256,
            MediaCrypto.MediaType type) {
        if (url != null && !url.isEmpty()) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaDownloader.downloadByUrl(url, mediaKey, fileEncSha256, type);
                } catch (IOException | InterruptedException e) {
                    throw new CompletionException(e);
                }
            });
        }
        if (directPath == null || directPath.isEmpty()) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("both url and directPath are empty"));
        }
        return refreshMediaConn().thenCompose(mc ->
            CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaDownloader.downloadByDirectPath(
                        mc, directPath, mediaKey, fileEncSha256, type);
                } catch (IOException | InterruptedException e) {
                    throw new CompletionException(e);
                }
            }));
    }

    CompletableFuture<JaWaClient.MediaUpload> encryptAndUpload(
            byte[] bytes,
            MediaCrypto.MediaType type) {
        return encryptAndUpload(bytes, type, Bytes.random(32));
    }

    CompletableFuture<JaWaClient.MediaUpload> encryptAndUpload(
            byte[] bytes,
            MediaCrypto.MediaType type,
            byte[] mediaKey) {
        MediaCrypto.EncryptedMedia enc =
            MediaCrypto.encrypt(bytes, mediaKey, type);
        return refreshMediaConn().thenCompose(mc ->
            CompletableFuture.supplyAsync(() -> {
                try {
                    MediaUploader.Result up =
                        MediaUploader.upload(mc, enc, type);
                    return new JaWaClient.MediaUpload(mediaKey, enc, up);
                } catch (IOException | InterruptedException e) {
                    throw new CompletionException(e);
                }
            }, VIRTUAL));
    }

    public CompletableFuture<String> sendImage(
            String chatJid,
            byte[] imageBytes,
            String mimetype,
            String caption) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMedia(chatJid, imageBytes, "image", mimetype, caption);
        }
        return encryptAndUpload(imageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    imageBytes.length, mimetype, caption)));
    }

    public CompletableFuture<String> sendImageViewOnce(
            String chatJid, byte[] imageBytes, String mimetype, String caption) {
        return encryptAndUpload(imageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    imageBytes.length, mimetype, caption);
                return c.messageOps.sendBuiltMessage(chatJid, MessageEncoder.viewOnceWrap(inner));
            });
    }

    public CompletableFuture<String> sendVideoViewOnce(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMedia(chatJid, videoBytes, "video", mimetype, caption);
        }
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype, caption, seconds, width, height);
                return c.messageOps.sendBuiltMessage(chatJid, MessageEncoder.viewOnceWrap(inner));
            });
    }

    public CompletableFuture<String> sendAudioViewOnce(
            String chatJid, byte[] audioBytes, String mimetype, int seconds, boolean ptt) {
        return encryptAndUpload(audioBytes, MediaCrypto.MediaType.AUDIO)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.audioMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    audioBytes.length, mimetype, seconds, ptt);
                return c.messageOps.sendBuiltMessage(chatJid, MessageEncoder.viewOnceExtensionWrap(inner));
            });
    }

    public CompletableFuture<String> sendVideo(
            String chatJid,
            byte[] videoBytes,
            String mimetype,
            String caption,
            int seconds,
            int width,
            int height) {
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    caption, seconds, width, height)));
    }

    public CompletableFuture<String> sendVideo(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height, boolean gifPlayback) {
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    caption, seconds, width, height, gifPlayback, false)));
    }

    public CompletableFuture<String> sendGif(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height) {
        return sendVideo(chatJid, videoBytes, mimetype, caption,
            seconds, width, height, true);
    }

    public CompletableFuture<String> sendGif(
            String chatJid, byte[] videoBytes, String caption) {
        return sendGif(chatJid, videoBytes, "video/mp4", caption, 0, 0, 0);
    }

    public CompletableFuture<String> sendPtv(
            String chatJid, byte[] videoBytes, String mimetype,
            int seconds, int width, int height) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMedia(chatJid, videoBytes, "ptv", mimetype, null);
        }
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    null, seconds, width, height, false, true)));
    }

    public CompletableFuture<String> sendPtv(
            String chatJid, byte[] videoBytes, int seconds) {
        return sendPtv(chatJid, videoBytes, "video/mp4", seconds, 0, 0);
    }

    public CompletableFuture<String> sendAudio(
            String chatJid,
            byte[] audioBytes,
            String mimetype,
            int seconds,
            boolean ptt) {
        return encryptAndUpload(audioBytes, MediaCrypto.MediaType.AUDIO)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.audioMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    audioBytes.length, mimetype, seconds, ptt)));
    }

    public CompletableFuture<String> sendDocument(
            String chatJid,
            byte[] documentBytes,
            String mimetype,
            String fileName,
            String title) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMedia(chatJid, documentBytes, "document", mimetype, fileName);
        }
        return encryptAndUpload(documentBytes, MediaCrypto.MediaType.DOCUMENT)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.documentMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    documentBytes.length, mimetype, fileName, title)));
    }

    public CompletableFuture<String> sendSticker(
            String chatJid,
            byte[] webpBytes,
            boolean isAnimated) {
        if (chatJid.endsWith("@newsletter")) {
            return c.newsletterOps.sendNewsletterMedia(chatJid, webpBytes, "sticker", "image/webp", null);
        }
        return encryptAndUpload(webpBytes, MediaCrypto.MediaType.STICKER)
            .thenCompose(u -> c.messageOps.sendBuiltMessage(chatJid,
                MessageEncoder.stickerMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    webpBytes.length, isAnimated)));
    }

    public CompletableFuture<String> sendSticker(
            String chatJid, byte[] webpBytes, boolean isAnimated,
            MediaMessages.StickerMetadata metadata) {
        final byte[] prepared;
        try {
            prepared = metadata == null ? webpBytes
                : MediaMessages.withStickerMetadata(webpBytes, metadata);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return sendSticker(chatJid, prepared, isAnimated);
    }

    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes) {
        return sendSticker(chatJid, webpBytes, false);
    }

    CompletableFuture<Wa.Message> uploadImageMessage(
            byte[] bytes, String mimetype, String caption) {
        return encryptAndUpload(bytes, MediaCrypto.MediaType.IMAGE)
            .thenApply(u -> MessageEncoder.imageMessage(
                u.upload().url(), u.upload().directPath(), u.mediaKey(),
                u.enc().fileSha256(), u.enc().fileEncSha256(),
                bytes.length, mimetype, caption));
    }

    CompletableFuture<Wa.Message> uploadVideoMessage(
            byte[] bytes, String mimetype, String caption,
            int seconds, int width, int height) {
        return encryptAndUpload(bytes, MediaCrypto.MediaType.VIDEO)
            .thenApply(u -> MessageEncoder.videoMessage(
                u.upload().url(), u.upload().directPath(), u.mediaKey(),
                u.enc().fileSha256(), u.enc().fileEncSha256(),
                bytes.length, mimetype, caption, seconds, width, height));
    }

    /** Sends an album header followed by associated image/video children. */
    public CompletableFuture<List<String>> sendAlbum(
            String chatJid, List<MediaMessages.AlbumItem> items) {
        if (items == null || items.size() < 2) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("album requires at least two items"));
        }
        int images = (int) items.stream().filter(i -> !i.video()).count();
        int videos = items.size() - images;
        return c.messageOps.sendBuiltMessage(chatJid, MediaMessages.album(images, videos))
            .thenCompose(parentId -> {
                CompletableFuture<List<String>> chain =
                    CompletableFuture.completedFuture(new ArrayList<>(List.of(parentId)));
                for (int i = 0; i < items.size(); i++) {
                    int index = i;
                    MediaMessages.AlbumItem item = items.get(i);
                    chain = chain.thenCompose(ids -> {
                        CompletableFuture<Wa.Message> uploaded = item.video()
                            ? uploadVideoMessage(item.bytes(), item.mimetype(),
                                item.caption(), item.seconds(), item.width(), item.height())
                            : uploadImageMessage(item.bytes(), item.mimetype(), item.caption());
                        return uploaded.thenCompose(child -> c.messageOps.sendBuiltMessage(chatJid,
                            MediaMessages.associatedChild(child, chatJid, parentId,
                                c.identityOps.ownBareJid(), true,
                                Wa.MessageAssociation.AssociationType.MEDIA_ALBUM, index)))
                            .thenApply(id -> { ids.add(id); return ids; });
                    });
                }
                return chain;
            });
    }

    /** Sends standard image first, then its HD dual-upload child. */
    public CompletableFuture<List<String>> sendImageHd(
            String chatJid, byte[] standardBytes, byte[] hdBytes,
            String mimetype, String caption) {
        return sendImage(chatJid, standardBytes, mimetype, caption)
            .thenCompose(parentId -> uploadImageMessage(hdBytes, mimetype, caption)
                .thenCompose(child -> c.messageOps.sendBuiltMessage(chatJid,
                    MediaMessages.associatedChild(child, chatJid, parentId,
                        c.identityOps.ownBareJid(), true,
                        Wa.MessageAssociation.AssociationType.HD_IMAGE_DUAL_UPLOAD, 0)))
                .thenApply(childId -> List.of(parentId, childId)));
    }

    /** Sends standard video first, then its HD dual-upload child. */
    public CompletableFuture<List<String>> sendVideoHd(
            String chatJid, byte[] standardBytes, byte[] hdBytes,
            String mimetype, String caption, int seconds, int width, int height) {
        return sendVideo(chatJid, standardBytes, mimetype, caption, seconds, width, height)
            .thenCompose(parentId -> uploadVideoMessage(
                    hdBytes, mimetype, caption, seconds, width, height)
                .thenCompose(child -> c.messageOps.sendBuiltMessage(chatJid,
                    MediaMessages.associatedChild(child, chatJid, parentId,
                        c.identityOps.ownBareJid(), true,
                        Wa.MessageAssociation.AssociationType.HD_VIDEO_DUAL_UPLOAD, 0)))
                .thenApply(childId -> List.of(parentId, childId)));
    }

    /** Sends a sticker with an embedded Ogg Opus or MP4/M4A sound clip. */
    public CompletableFuture<String> sendStickerWithSound(
            String chatJid, byte[] webpBytes, boolean animated,
            byte[] soundBytes, String soundMimetype, int soundSeconds) {
        if (chatJid.endsWith("@newsletter") || chatJid.endsWith("@bot")
                || StatusMessages.STATUS_BROADCAST_JID.equals(chatJid)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "sticker sound is not accepted in channels, status, or bots"));
        }
        boolean oggOpus = soundBytes != null && soundBytes.length > 35
            && soundBytes[0] == 'O' && soundBytes[1] == 'g'
            && soundBytes[2] == 'g' && soundBytes[3] == 'S'
            && new String(soundBytes, 28, 8, StandardCharsets.US_ASCII)
                .startsWith("OpusHead");
        boolean mp4 = soundBytes != null && soundBytes.length > 8
            && soundBytes[4] == 'f' && soundBytes[5] == 't'
            && soundBytes[6] == 'y' && soundBytes[7] == 'p';
        if (soundBytes == null || soundBytes.length == 0
                || soundBytes.length > 1_000_000 || soundSeconds > 30
                || (!oggOpus && !mp4)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "sticker sound must be at most 1 MB and 30 seconds"));
        }
        return encryptAndUpload(webpBytes, MediaCrypto.MediaType.STICKER)
            .thenCompose(stickerUpload -> encryptAndUpload(
                    soundBytes, MediaCrypto.MediaType.AUDIO)
                .thenCompose(soundUpload -> {
                    Wa.Message sticker = MessageEncoder.stickerMessage(
                        stickerUpload.upload().url(), stickerUpload.upload().directPath(),
                        stickerUpload.mediaKey(), stickerUpload.enc().fileSha256(),
                        stickerUpload.enc().fileEncSha256(), webpBytes.length, animated);
                    Wa.Message audio = MessageEncoder.audioMessage(
                        soundUpload.upload().url(), soundUpload.upload().directPath(),
                        soundUpload.mediaKey(), soundUpload.enc().fileSha256(),
                        soundUpload.enc().fileEncSha256(), soundBytes.length,
                        soundMimetype, soundSeconds, false);
                    return c.messageOps.sendBuiltMessage(chatJid,
                        MediaMessages.stickerWithSound(sticker, audio));
                }));
    }

    /** Zips, encrypts, uploads, and sends a complete sticker pack. */
    public CompletableFuture<String> sendStickerPack(
            String chatJid, MediaMessages.StickerPack pack) {
        if (chatJid.endsWith("@newsletter")) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "channels do not accept sticker packs"));
        }
        byte[] archive;
        try {
            archive = MediaMessages.stickerPackArchive(pack);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        String packId = pack.packId() != null && !pack.packId().isBlank()
            ? pack.packId() : java.util.UUID.randomUUID().toString();
        return encryptAndUpload(archive, MediaCrypto.MediaType.STICKER_PACK)
            .thenCompose(archiveUpload -> encryptAndUpload(
                    pack.coverPng(), MediaCrypto.MediaType.STICKER_PACK_THUMBNAIL,
                    archiveUpload.mediaKey())
                .thenCompose(thumbUpload -> c.messageOps.sendBuiltMessage(chatJid,
                    MediaMessages.stickerPackMessage(pack, packId,
                        archiveUpload.upload().url(), archiveUpload.upload().directPath(),
                        archiveUpload.mediaKey(), archiveUpload.enc().fileSha256(),
                        archiveUpload.enc().fileEncSha256(),
                        archiveUpload.enc().uploadBytes().length, archive.length,
                        thumbUpload.upload().directPath(), thumbUpload.enc().fileSha256(),
                        thumbUpload.enc().fileEncSha256(), 96, 96))));
    }

    /**
     * Downloads media and, on CDN 404/410, automatically requests a
     * re-upload, waits for the encrypted notification, and retries once
     * with the fresh direct path.
     */
    public CompletableFuture<byte[]> downloadMediaWithRetry(
            MessageReceiver.Decoded target) {
        return downloadMediaWithRetry(target, java.time.Duration.ofSeconds(30));
    }

    public CompletableFuture<byte[]> downloadMediaWithRetry(
            MessageReceiver.Decoded target, java.time.Duration timeout) {
        MediaDownloader.MediaReference ref =
            MediaDownloader.referenceOf(target.message());
        if (ref == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message has no downloadable media"));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return MediaDownloader.downloadStrict(ref, null);
            } catch (MediaDownloader.ExpiredMediaException expired) {
                return null;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }).thenCompose(bytes -> {
            if (bytes != null) return CompletableFuture.completedFuture(bytes);
            CompletableFuture<Wa.MediaRetryNotification> pending =
                new CompletableFuture<>();
            var existing = c.pendingMediaRetries.putIfAbsent(target.msgId(), pending);
            if (existing != null) pending = existing;
            c.pendingMediaRetryKeys.put(target.msgId(), ref.mediaKey());
            var awaited = pending;
            CompletableFuture<Void> receiptSent = existing != null
                ? CompletableFuture.completedFuture(null)
                : sendMediaRetryReceipt(target, ref.mediaKey());
            return receiptSent
                .thenCompose(v -> awaited.orTimeout(
                    timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
                .thenCompose(notification -> {
                    if (notification.getResult()
                            != Wa.MediaRetryNotification.ResultType.SUCCESS
                            || notification.getDirectPath().isBlank()) {
                        return CompletableFuture.failedFuture(new IllegalStateException(
                            "media re-upload failed: " + notification.getResult()));
                    }
                    return CompletableFuture.supplyAsync(() -> {
                        try {
                            return MediaDownloader.downloadStrict(
                                ref, notification.getDirectPath());
                        } catch (Exception e) {
                            throw new CompletionException(e);
                        }
                    });
                })
                .whenComplete((result, error) -> {
                    c.pendingMediaRetries.remove(target.msgId(), awaited);
                });
        });
    }

    void handleMediaRetryNotification(BinaryNode receipt) {
        String msgId = receipt.attr("id");
        BinaryNode error = receipt.child("error");
        if (msgId != null && error != null) {
            CompletableFuture<Wa.MediaRetryNotification> pending =
                c.pendingMediaRetries.remove(msgId);
            c.pendingMediaRetryKeys.remove(msgId);
            if (pending != null) {
                pending.completeExceptionally(new IllegalStateException(
                    "media re-upload unavailable, error " + error.attr("code")));
            }
            return;
        }
        BinaryNode encrypt = receipt.child("encrypt");
        if (msgId == null || encrypt == null) return;
        BinaryNode encP = encrypt.child("enc_p");
        BinaryNode encIv = encrypt.child("enc_iv");
        byte[] mediaKey = c.pendingMediaRetryKeys.get(msgId);
        if (encP == null || encIv == null || mediaKey == null) return;
        try {
            Wa.MediaRetryNotification notification =
                decryptMediaRetryNotification(
                    encP.bytesContent(), encIv.bytesContent(), msgId, mediaKey);
            if (!msgId.equals(notification.getStanzaId())) {
                throw new IllegalStateException("media retry stanza id mismatch");
            }
            CompletableFuture<Wa.MediaRetryNotification> pending =
                c.pendingMediaRetries.remove(msgId);
            c.pendingMediaRetryKeys.remove(msgId);
            if (pending != null) pending.complete(notification);
            try { c.listener.onMediaRetry(notification); }
            catch (Throwable t) { JaWaClient.LOG.warn("Failed to dispatch onMediaRetry", t); }
        } catch (Throwable t) {
            JaWaClient.LOG.warn("Failed to decrypt media retry notification {}", msgId, t);
        }
    }

    public CompletableFuture<Void> deleteMedia(
            String directPath, byte[] encFileHash, MediaCrypto.MediaType type) {
        return refreshMediaConn().thenAcceptAsync(conn -> {
            try {
                MediaUploader.delete(conn, directPath, encFileHash, type);
            } catch (Exception e) {
                JaWaClient.LOG.warn("Failed deleting media: {}", e.toString());
            }
        });
    }

    public CompletableFuture<MediaConn> refreshMediaConn() {
        CompletableFuture<MediaConn> pending;
        synchronized (c.mediaConnLock) {
            MediaConn cached = c.mediaConnCache;
            if (cached != null && cached.usable() && !cached.isExpired(Instant.now())) {
                return CompletableFuture.completedFuture(cached);
            }
            if (c.mediaConnInFlight != null) {
                return c.mediaConnInFlight.thenApply(conn -> conn);
            }
            pending = new CompletableFuture<>();
            c.mediaConnInFlight = pending;
        }
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = MediaConn.buildQuery(iqId);
        try {
            c.connectionOps.sendIqAsync(iq).whenComplete((resp, err) -> {
                MediaConn fresh = null;
                Throwable failure = err;
                if (err == null) {
                    if ("error".equals(resp.attr("type"))) {
                        failure = new IllegalStateException("mediaConn IQ rejected");
                    } else {
                        fresh = MediaConn.parseResponse(resp);
                        if (fresh == null) {
                            failure = new IllegalStateException("malformed mediaConn response");
                        }
                    }
                }
                synchronized (c.mediaConnLock) {
                    if (c.mediaConnInFlight == pending) c.mediaConnInFlight = null;
                    if (fresh != null) c.mediaConnCache = fresh;
                }
                if (fresh != null) pending.complete(fresh);
                else pending.completeExceptionally(failure);
            });
        } catch (RuntimeException e) {
            synchronized (c.mediaConnLock) {
                if (c.mediaConnInFlight == pending) c.mediaConnInFlight = null;
            }
            pending.completeExceptionally(e);
        }
        return pending.thenApply(conn -> conn);
    }

    void uploadPreKeys() {
        var preKeys = PreKeyManager.generate(c.creds, c.signalStore, JaWaClient.PRE_KEY_UPLOAD_COUNT);
        if (preKeys.isEmpty()) {
            JaWaClient.LOG.debug("No new pre-keys to upload");
            return;
        }

        for (var entry : preKeys.entrySet()) {
            try {
                byte[] prefixedPub = Curve25519.prependType(entry.getValue().publicKey());
                ECKeyPair kp =
                    new ECKeyPair(
                        Curve.decodePoint(prefixedPub, 0),
                        Curve.decodePrivatePoint(entry.getValue().privateKey()));
                c.protocolStore.storePreKey(entry.getKey(),
                    new PreKeyRecord(entry.getKey(), kp));
            } catch (InvalidKeyException e) {
                JaWaClient.LOG.warn("Failed to seed pre-key {} into protocolStore", entry.getKey(), e);
            }
        }
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = PreKeyManager.buildUploadStanza(iqId, c.creds, preKeys);
        c.connectionOps.sendIq(iq, response -> {
            if ("error".equals(response.attr("type"))) {
                JaWaClient.LOG.warn("Pre-key upload rejected: {}", response);
                return;
            }
            PreKeyManager.markUploaded(c.creds, preKeys);
            try { c.store.save(c.creds); } catch (Exception e) { JaWaClient.LOG.warn("Failed to save creds after pre-key upload", e); }
            JaWaClient.LOG.info("Uploaded {} pre-keys (ids {}..{})",
                preKeys.size(),
                preKeys.keySet().iterator().next(),
                preKeys.keySet().stream().reduce((a, b) -> b).get());
        });
        JaWaClient.LOG.debug("Sent pre-key upload IQ id={} ({} keys)", iqId, preKeys.size());
    }

    void uploadKyberPreKeys() {
        if (c.kyberPreKeyStore == null || c.creds.signedIdentityKey == null) return;
        try {
            var created = c.kyberPreKeyStore.ensureKeys(
                c.creds.signedIdentityKey.privateKey(), 20);
            if (!c.kyberPreKeyStore.uploaded()) {
                String iqId = c.connectionOps.newIqId();
                BinaryNode iq = PreKeyManager.buildKyberSetStanza(iqId,
                    c.kyberPreKeyStore.oneTimeKeys(),
                    c.kyberPreKeyStore.latestLastResort());
                c.connectionOps.sendIq(iq, response -> {
                    if ("error".equals(response.attr("type"))) {
                        JaWaClient.LOG.warn("Kyber pre-key upload rejected: {}", response);
                        return;
                    }
                    c.kyberPreKeyStore.markUploaded();
                    JaWaClient.LOG.info("Uploaded Kyber pre-keys (PQXDH)");
                });
            } else {
                var fresh = created.stream().filter(k -> !k.lastResort()).toList();
                if (!fresh.isEmpty()) {
                    String iqId = c.connectionOps.newIqId();
                    c.connectionOps.sendIq(PreKeyManager.buildKyberAddStanza(iqId, fresh), response -> {
                        if ("error".equals(response.attr("type"))) {
                            JaWaClient.LOG.warn("Kyber pre-key replenish rejected: {}", response);
                        } else {
                            JaWaClient.LOG.info("Replenished {} Kyber pre-key(s)", fresh.size());
                        }
                    });
                }
            }
        } catch (Throwable t) {
            JaWaClient.LOG.warn("Kyber pre-key upload failed: {}", t.toString());
        }
    }

    /**
     * Downloads (or inflates inline), decodes, and extracts one history
     * chunk. LID mappings, tctokens, and message secrets are persisted
     * before the returned future completes.
     */
    public CompletableFuture<HistorySyncManager.Chunk> downloadHistorySync(
            Wa.Message.HistorySyncNotification notification) {
        if (notification == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("notification is null"));
        }
        CompletableFuture<byte[]> payload;
        if (HistorySyncManager.hasInlinePayload(notification)) {
            payload = CompletableFuture.completedFuture(
                notification.getInitialHistBootstrapInlinePayload()
                    .toByteArray());
        } else if (!notification.getDirectPath().isBlank()
                && notification.getMediaKey().size() == 32) {
            payload = downloadMedia(null, notification.getDirectPath(),
                notification.getMediaKey().toByteArray(),
                notification.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.HISTORY);
        } else {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "history notification has no inline payload or media blob"));
        }
        return payload.thenApplyAsync(deflated -> {
            try {
                if (deflated == null) {
                    throw new IOException("history blob download failed");
                }
                HistorySyncManager.verifyPayloadHash(notification, deflated);
                Wa.HistorySync sync =
                    HistorySyncManager.decodePayload(deflated);
                HistorySyncManager.Chunk chunk = HistorySyncManager.process(
                    notification, sync, c.identityManager, c.messageSecrets,
                    c.identityOps.ownJids());
                c.identityOps.syncLegacyLidMap();
                return chunk;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    public CompletableFuture<Void> sendMediaRetryReceipt(
            String messageId, String chatJid, String senderJid,
            boolean isFromMe, boolean isGroup, byte[] mediaKey) {
        return CompletableFuture.runAsync(() -> {
            try {
                if (c.creds == null || c.creds.meJid == null) {
                    throw new IllegalStateException("Not logged in");
                }
                String ownJid = Jid.bare(c.creds.meJid);
                byte[] retryKey = Hkdf.derive(
                    mediaKey, null, "WhatsApp Media Retry Notification".getBytes(StandardCharsets.UTF_8), 32);
                Wa.ServerErrorReceipt receipt = Wa.ServerErrorReceipt.newBuilder()
                    .setStanzaId(messageId)
                    .build();
                byte[] plaintext = receipt.toByteArray();
                byte[] iv = Bytes.random(12);
                byte[] ciphertext = AesGcm.encrypt(
                    retryKey, iv, plaintext, messageId.getBytes(StandardCharsets.UTF_8));

                Map<String, String> rmrAttrs = new LinkedHashMap<>();
                rmrAttrs.put("jid", chatJid);
                rmrAttrs.put("from_me", String.valueOf(isFromMe));
                if (isGroup && senderJid != null && !senderJid.isBlank()) {
                    rmrAttrs.put("participant", senderJid);
                }

                List<BinaryNode> encryptChildren = List.of(
                    new BinaryNode("enc_p", Map.of(), ciphertext),
                    new BinaryNode("enc_iv", Map.of(), iv)
                );

                BinaryNode encryptNode = new BinaryNode("encrypt", Map.of(), encryptChildren);
                BinaryNode rmrNode = new BinaryNode("rmr", rmrAttrs, null);

                Map<String, String> receiptAttrs = new LinkedHashMap<>();
                receiptAttrs.put("id", messageId);
                receiptAttrs.put("to", ownJid);
                receiptAttrs.put("type", "server-error");

                BinaryNode receiptStanza = new BinaryNode("receipt", receiptAttrs, List.of(encryptNode, rmrNode));
                c.messageOps.send(receiptStanza);
            } catch (Exception e) {
                JaWaClient.LOG.error("Failed to send media retry receipt: {}", e.getMessage(), e);
                throw new RuntimeException(e);
            }
        });
    }

    public CompletableFuture<Void> sendMediaRetryReceipt(
            MessageReceiver.Decoded target, byte[] mediaKey) {
        boolean isGroup = target.groupJid() != null && !target.groupJid().isBlank();
        String chatJid = target.chatJid();
        boolean isFromMe = c.identityOps.isOwnSender(target.senderJid());
        return sendMediaRetryReceipt(target.msgId(), chatJid, target.senderJid(), isFromMe, isGroup, mediaKey);
    }

    public static Wa.MediaRetryNotification decryptMediaRetryNotification(
            byte[] ciphertext, byte[] iv, String messageId, byte[] mediaKey) {
        byte[] retryKey = Hkdf.derive(
            mediaKey, null, "WhatsApp Media Retry Notification".getBytes(StandardCharsets.UTF_8), 32);
        byte[] plaintext = AesGcm.decrypt(
            retryKey, iv, ciphertext, messageId.getBytes(StandardCharsets.UTF_8));
        try {
            return Wa.MediaRetryNotification.parseFrom(plaintext);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse MediaRetryNotification", e);
        }
    }
}
