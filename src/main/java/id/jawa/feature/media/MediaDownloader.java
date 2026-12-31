package id.jawa.feature.media;

import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.protocol.connection.ProxyConfig;
import id.jawa.proto.Wa;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Handles fetching and decrypting WhatsApp media attachments (images, audio, video, documents, stickers).
 * <p>
 * Supports unwrapping ephemeral and view-once containers, downloading from direct CDN paths or URLs,
 * and performing CBC/CTR/GCM media decryption.
 */
public final class MediaDownloader {

    private static final Logger LOG = LoggerFactory.getLogger(MediaDownloader.class);
    private static volatile ProxyConfig proxy;
    private static volatile HttpClient httpClient =
        ProxyConfig.httpClient(null, Duration.ofSeconds(15));

    public static void setProxy(ProxyConfig proxyConfig) {
        proxy = proxyConfig;
        httpClient = ProxyConfig.httpClient(proxyConfig, Duration.ofSeconds(15));
    }

    public static ProxyConfig proxy() {
        return proxy;
    }

    private static HttpClient http() {
        return httpClient;
    }

    private MediaDownloader() {}

    public static final class ExpiredMediaException extends IOException {
        private final int statusCode;
        public ExpiredMediaException(int statusCode, String url) {
            super("media expired: HTTP " + statusCode + " " + url);
            this.statusCode = statusCode;
        }
        public int statusCode() { return statusCode; }
    }

    public record MediaReference(String url, String directPath, byte[] mediaKey,
                                 byte[] fileEncSha256, MediaCrypto.MediaType type) {}

    public static MediaReference referenceOf(Wa.Message msg) {
        Wa.Message inner = unwrap(msg);
        if (inner == null) return null;
        if (inner.hasImageMessage()) {
            var m = inner.getImageMessage();
            return new MediaReference(m.getUrl(), m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.IMAGE);
        }
        if (inner.hasVideoMessage() || inner.hasPtvMessage()) {
            var m = inner.hasVideoMessage() ? inner.getVideoMessage() : inner.getPtvMessage();
            return new MediaReference(m.getUrl(), m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.VIDEO);
        }
        if (inner.hasAudioMessage()) {
            var m = inner.getAudioMessage();
            return new MediaReference(m.getUrl(), m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.AUDIO);
        }
        if (inner.hasDocumentMessage()) {
            var m = inner.getDocumentMessage();
            return new MediaReference(m.getUrl(), m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.DOCUMENT);
        }
        if (inner.hasStickerMessage()) {
            var m = inner.getStickerMessage();
            return new MediaReference(m.getUrl(), m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.IMAGE);
        }
        if (inner.hasStickerPackMessage()) {
            var m = inner.getStickerPackMessage();
            return new MediaReference("", m.getDirectPath(),
                m.getMediaKey().toByteArray(), m.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.STICKER_PACK);
        }
        return null;
    }

    public static Wa.Message unwrap(Wa.Message msg) {
        while (msg != null) {
            Wa.Message associated = MediaMessages.unwrapAssociated(msg);
            if (associated != msg) {
                msg = associated;
            } else if (msg.hasEphemeralMessage() && msg.getEphemeralMessage().hasMessage()) {
                msg = msg.getEphemeralMessage().getMessage();
            } else if (msg.hasViewOnceMessage() && msg.getViewOnceMessage().hasMessage()) {
                msg = msg.getViewOnceMessage().getMessage();
            } else if (msg.hasViewOnceMessageV2() && msg.getViewOnceMessageV2().hasMessage()) {
                msg = msg.getViewOnceMessageV2().getMessage();
            } else if (msg.hasDocumentWithCaptionMessage() && msg.getDocumentWithCaptionMessage().hasMessage()) {
                msg = msg.getDocumentWithCaptionMessage().getMessage();
            } else if (msg.hasDeviceSentMessage() && msg.getDeviceSentMessage().hasMessage()) {
                msg = msg.getDeviceSentMessage().getMessage();
            } else {
                break;
            }
        }
        return msg;
    }

    public static byte[] download(Wa.Message msg) {
        MediaReference ref = referenceOf(msg);
        if (ref == null) return null;
        String url = resolveUrl(ref.url(), ref.directPath());
        return fetchAndDecrypt(url, ref.mediaKey(), ref.type());
    }

    public static byte[] downloadStrict(Wa.Message msg)
            throws IOException, InterruptedException {
        MediaReference ref = referenceOf(msg);
        if (ref == null) return null;
        return downloadStrict(ref, null);
    }

    public static byte[] downloadStrict(MediaReference ref, String directPathOverride)
            throws IOException, InterruptedException {
        String directPath = directPathOverride != null && !directPathOverride.isBlank()
            ? directPathOverride : ref.directPath();
        String url = directPathOverride != null && !directPathOverride.isBlank()
            ? resolveUrl(null, directPath)
            : resolveUrl(ref.url(), directPath);
        return fetchAndDecryptStrict(url, ref.mediaKey(), ref.type());
    }

    public static byte[] download(MessageReceiver.Decoded target) {
        if (target == null) return null;
        return download(target.message());
    }

    private static String resolveUrl(String url, String directPath) {
        if (url != null && !url.isBlank()) return url;
        if (directPath != null && !directPath.isBlank()) {
            return "https://mmg.whatsapp.net" + (directPath.startsWith("/") ? directPath : "/" + directPath);
        }
        return null;
    }

    public static byte[] downloadByUrl(String url, byte[] mediaKey, byte[] fileEncSha256, MediaCrypto.MediaType type) throws IOException, InterruptedException {
        return fetchAndDecryptStrict(url, mediaKey, type);
    }

    public static byte[] downloadByDirectPath(MediaConn conn, String directPath, byte[] mediaKey, byte[] fileEncSha256, MediaCrypto.MediaType type) throws IOException, InterruptedException {
        if (conn == null || conn.hosts().isEmpty()) {
            throw new IllegalArgumentException("MediaConn has no hosts");
        }
        String path = directPath.startsWith("/") ? directPath : "/" + directPath;
        for (String host : conn.hosts()) {
            String fullUrl = "https://" + host + path;
            try {
                return fetchAndDecryptStrict(fullUrl, mediaKey, type);
            } catch (ExpiredMediaException e) {
                if (host.equals(conn.hosts().get(conn.hosts().size() - 1))) throw e;
            }
        }
        throw new IOException("Failed downloading media from all MediaConn hosts");
    }

    public static byte[] fetchAndDecrypt(String url, byte[] mediaKey, MediaCrypto.MediaType type) {
        try {
            return fetchAndDecryptStrict(url, mediaKey, type);
        } catch (Exception e) {
            LOG.warn("Failed downloading and decrypting media from {}: {}", url, e.toString());
            return null;
        }
    }

    public static byte[] fetchAndDecryptStrict(String url, byte[] mediaKey,
                                               MediaCrypto.MediaType type)
            throws IOException, InterruptedException {
        if (url == null || url.isBlank() || mediaKey == null || mediaKey.length == 0) {
            throw new IOException("media url and mediaKey are required");
        }
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build();
        HttpResponse<byte[]> response =
            http().send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() == 404 || response.statusCode() == 410) {
            throw new ExpiredMediaException(response.statusCode(), url);
        }
        if (response.statusCode() != 200) {
            throw new IOException("media HTTP download failed: " + response.statusCode());
        }
        return MediaCrypto.decrypt(response.body(), mediaKey, type);
    }
}
