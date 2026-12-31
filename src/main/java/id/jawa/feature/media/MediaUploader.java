package id.jawa.feature.media;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.protocol.connection.ProxyConfig;

/**
 * Handles uploading encrypted media payloads to WhatsApp MMS CDN servers.
 * <p>
 * Supports auth bearer token dispatch, chunk streaming, and direct path resolution.
 */
public final class MediaUploader {

    private static final Logger LOG = LoggerFactory.getLogger(MediaUploader.class);

    private static volatile ProxyConfig proxy;
    private static volatile HttpClient httpClient =
        ProxyConfig.httpClient(null, Duration.ofSeconds(8));

    public static void setProxy(ProxyConfig proxyConfig) {
        proxy = proxyConfig;
        httpClient = ProxyConfig.httpClient(proxyConfig, Duration.ofSeconds(8));
    }

    public static ProxyConfig proxy() {
        return proxy;
    }

    private static HttpClient http() {
        return httpClient;
    }

    private static final Map<MediaCrypto.MediaType, String> MMS_TYPE = Map.of(
        MediaCrypto.MediaType.IMAGE,    "image",
        MediaCrypto.MediaType.STICKER,  "sticker",
        MediaCrypto.MediaType.VIDEO,    "video",
        MediaCrypto.MediaType.AUDIO,    "audio",
        MediaCrypto.MediaType.DOCUMENT, "document",
        MediaCrypto.MediaType.STICKER_PACK, "sticker-pack",
        MediaCrypto.MediaType.STICKER_PACK_THUMBNAIL, "thumbnail-sticker-pack",
        MediaCrypto.MediaType.LINK_THUMBNAIL, "thumbnail-link",
        MediaCrypto.MediaType.HISTORY,  "md-msg-hist"
    );

    private MediaUploader() {}

    public record Result(String url, String directPath, String handle,
                         String metadataUrl, String thumbnailDirectPath,
                         byte[] fileSha256, long fileLength, String mediaId) {
        public Result(String url, String directPath, String handle) {
            this(url, directPath, handle, null, null, null, 0L, null);
        }
    }

    /** Plaintext (unencrypted) upload paths for newsletter/channel media. */
    private static final Map<String, String> NEWSLETTER_PATHS = Map.of(
        "image", "/newsletter/newsletter-image",
        "video", "/newsletter/newsletter-video",
        "gif", "/newsletter/newsletter-gif",
        "audio", "/newsletter/newsletter-audio",
        "ptt", "/newsletter/newsletter-ptt",
        "ptv", "/newsletter/newsletter-ptv",
        "document", "/newsletter/newsletter-document",
        "sticker", "/newsletter/newsletter-sticker",
        "sticker-pack", "/newsletter/newsletter-sticker-pack",
        "thumbnail-link", "/newsletter/newsletter-thumbnail-link"
    );

    public static String newsletterUploadPath(String mediaKind) {
        String path = NEWSLETTER_PATHS.get(mediaKind);
        if (path == null) {
            throw new IllegalArgumentException("unsupported newsletter media kind: " + mediaKind);
        }
        return path;
    }

    /**
     * Uploads unencrypted media to a newsletter MMS endpoint. Channel media
     * is plaintext: the returned handle becomes the stanza {@code media_id}
     * and the proto carries url/directPath/fileSha256 without a media key.
     */
    public static Result uploadNewsletterPlaintext(MediaConn mediaConn, byte[] bytes,
                                                   String mediaKind, String mimetype)
            throws IOException, InterruptedException {
        if (mediaConn.hosts().isEmpty()) {
            throw new IllegalStateException("mediaConn has no hosts");
        }
        String path = newsletterUploadPath(mediaKind);
        byte[] fileSha256 = id.jawa.protocol.crypto.Sha256.hash(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(fileSha256);
        String tokenForPath = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String authForQuery = URLEncoder.encode(mediaConn.auth(), StandardCharsets.UTF_8);
        String mediaId = String.valueOf(
            java.util.concurrent.ThreadLocalRandom.current().nextLong(1_000_000_000L));

        HttpResponse<String> resp = null;
        IOException lastError = null;
        for (String host : mediaConn.hosts()) {
            URI uri = URI.create("https://" + host + path + "/" + tokenForPath
                + "?auth=" + authForQuery + "&token=" + tokenForPath + "&media_id=" + mediaId);
            HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .header("Content-Type", mimetype != null ? mimetype : "application/octet-stream")
                .timeout(Duration.ofMinutes(2))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
            LOG.debug("Uploading {} plaintext newsletter bytes to {} (kind={})",
                bytes.length, host, mediaKind);
            try {
                resp = http().send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) break;
                lastError = new IOException("newsletter media upload failed: HTTP "
                    + resp.statusCode() + ": " + resp.body());
                resp = null;
            } catch (IOException e) {
                lastError = e;
                LOG.debug("Newsletter upload host {} failed: {}", host, e.toString());
            }
        }
        if (resp == null) throw lastError != null ? lastError
            : new IOException("newsletter media upload failed on all hosts");
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IOException("newsletter media upload failed: HTTP "
                + resp.statusCode() + ": " + resp.body());
        }
        String body = resp.body();
        String url = extractJsonString(body, "url");
        String directPath = extractJsonString(body, "direct_path");
        if (url == null || directPath == null) {
            throw new IOException("newsletter media upload response missing url/direct_path: " + body);
        }
        return new Result(url, directPath, extractJsonString(body, "handle"),
            extractJsonString(body, "metadata_url"),
            extractJsonString(body, "thumbnail_direct_path"),
            fileSha256, bytes.length, mediaId);
    }

    public static Result upload(MediaConn mediaConn,
                                MediaCrypto.EncryptedMedia enc,
                                MediaCrypto.MediaType type) throws IOException, InterruptedException {
        if (mediaConn.hosts().isEmpty()) {
            throw new IllegalStateException("mediaConn has no hosts");
        }
        String mmsType = MMS_TYPE.get(type);
        if (mmsType == null) throw new IllegalArgumentException("unsupported media type: " + type);

        String token = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(enc.fileEncSha256());
        String tokenForPath = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String authForQuery = URLEncoder.encode(mediaConn.auth(), StandardCharsets.UTF_8);

        HttpResponse<String> resp = null;
        IOException lastError = null;
        for (String host : mediaConn.hosts()) {
            URI uri = URI.create("https://" + host + "/mms/" + mmsType + "/" + tokenForPath
                + "?auth=" + authForQuery + "&token=" + tokenForPath);
            HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .header("Content-Type", "application/octet-stream")
                .timeout(Duration.ofMinutes(2))
                .POST(HttpRequest.BodyPublishers.ofByteArray(enc.uploadBytes()))
                .build();
            LOG.debug("Uploading {} bytes to {} (mmsType={})", enc.uploadBytes().length, host, mmsType);
            try {
                resp = http().send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() == 200) break;
                lastError = new IOException("media upload failed: HTTP "
                    + resp.statusCode() + ": " + resp.body());
                resp = null;
            } catch (IOException e) {
                lastError = e;
                LOG.debug("Media upload host {} failed: {}", host, e.toString());
            }
        }
        if (resp == null) throw lastError != null ? lastError
            : new IOException("media upload failed on all hosts");

        if (resp.statusCode() != 200) {
            throw new IOException("media upload failed: HTTP " + resp.statusCode() + ": " + resp.body());
        }

        String body = resp.body();
        String url        = extractJsonString(body, "url");
        String directPath = extractJsonString(body, "direct_path");
        String handle     = extractJsonString(body, "handle");
        if (url == null || directPath == null) {
            throw new IOException("media upload response missing url/direct_path: " + body);
        }
        LOG.info("Uploaded {} bytes: url=[host]{}", enc.uploadBytes().length,
            directPath != null ? directPath : "");
        return new Result(url, directPath, handle);
    }


    public static Result uploadProductCatalogImage(MediaConn mediaConn, byte[] bytes)
            throws IOException, InterruptedException {
        if (mediaConn == null || mediaConn.hosts().isEmpty()) {
            throw new IllegalStateException("mediaConn has no hosts");
        }
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("product image is required");
        }
        byte[] fileSha256 = id.jawa.protocol.crypto.Sha256.hash(bytes);
        String token = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(fileSha256);
        String tokenForPath = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String authForQuery = URLEncoder.encode(mediaConn.auth(), StandardCharsets.UTF_8);
        HttpResponse<String> resp = null;
        IOException lastError = null;
        for (String host : mediaConn.hosts()) {
            URI uri = URI.create("https://" + host + "/product/image/"
                + tokenForPath + "?auth=" + authForQuery
                + "&token=" + tokenForPath);
            HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .header("Content-Type", "image/jpeg")
                .timeout(Duration.ofMinutes(2))
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build();
            try {
                resp = http().send(req,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) break;
                lastError = new IOException("product image upload failed: HTTP "
                    + resp.statusCode() + ": " + resp.body());
                resp = null;
            } catch (IOException e) {
                lastError = e;
            }
        }
        if (resp == null) {
            throw lastError != null ? lastError
                : new IOException("product image upload failed on all hosts");
        }
        String url = extractJsonString(resp.body(), "url");
        String directPath = extractJsonString(resp.body(), "direct_path");
        if (url == null && directPath != null) {
            url = "https://mmg.whatsapp.net" + directPath;
        }
        if (url == null) {
            throw new IOException(
                "product image upload response missing url/direct_path: "
                    + resp.body());
        }
        return new Result(url, directPath, extractJsonString(resp.body(), "handle"),
            null, null, fileSha256, bytes.length, null);
    }

    public static BusinessStanzas.CoverPhotoUpload uploadBizCoverPhoto(
            MediaConn mediaConn, byte[] imageBytes)
            throws IOException, InterruptedException {
        if (mediaConn == null || mediaConn.hosts().isEmpty()) {
            throw new IllegalStateException("mediaConn has no hosts");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IllegalArgumentException("cover photo image is required");
        }
        byte[] fileSha256 = id.jawa.protocol.crypto.Sha256.hash(imageBytes);
        String token = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(fileSha256);
        String tokenForPath = URLEncoder.encode(token, StandardCharsets.UTF_8);
        String authForQuery = URLEncoder.encode(mediaConn.auth(), StandardCharsets.UTF_8);
        String mediaId = String.valueOf(java.util.concurrent.ThreadLocalRandom
            .current().nextLong(1L, 281_474_976_710_656L));
        HttpResponse<String> resp = null;
        IOException lastError = null;
        for (String host : mediaConn.hosts()) {
            URI uri = URI.create("https://" + host + "/pps/biz-cover-photo/"
                + tokenForPath + "?auth=" + authForQuery + "&token=" + tokenForPath
                + "&media_id=" + mediaId);
            HttpRequest req = HttpRequest.newBuilder(uri)
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .header("Content-Type", "application/octet-stream")
                .timeout(Duration.ofMinutes(2))
                .POST(HttpRequest.BodyPublishers.ofByteArray(imageBytes))
                .build();
            try {
                resp = http().send(req,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300) break;
                lastError = new IOException("business cover photo upload failed: HTTP "
                    + resp.statusCode() + ": " + resp.body());
                resp = null;
            } catch (IOException e) {
                lastError = e;
                LOG.debug("Business cover upload host {} failed: {}", host, e.toString());
            }
        }
        if (resp == null) {
            throw lastError != null ? lastError
                : new IOException("business cover photo upload failed on all hosts");
        }
        return parseBizCoverUpload(resp.body());
    }

    public static BusinessStanzas.CoverPhotoUpload parseBizCoverUpload(String body)
            throws IOException {
        String id = extractJsonValue(body, "fbid");
        String token = extractJsonValue(body, "meta_hmac");
        String timestamp = extractJsonValue(body, "ts");
        if (id == null || id.isBlank() || token == null || token.isBlank()
                || timestamp == null || timestamp.isBlank()) {
            throw new IOException(
                "business cover photo upload response missing fbid/meta_hmac/ts: " + body);
        }
        return new BusinessStanzas.CoverPhotoUpload(id, token, timestamp);
    }

    private static String extractJsonValue(String json, String key) {
        if (json == null) return null;
        String needle = "\"" + key + "\"";
        int k = json.indexOf(needle);
        if (k < 0) return null;
        int colon = json.indexOf(':', k + needle.length());
        if (colon < 0) return null;
        int start = colon + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) start++;
        if (start < json.length() && json.charAt(start) == '"') {
            return extractJsonString(json, key);
        }
        int end = start;
        while (end < json.length()
                && "-+0123456789.eE".indexOf(json.charAt(end)) >= 0) {
            end++;
        }
        return end > start ? json.substring(start, end) : null;
    }

    private static String extractJsonString(String json, String key) {
        String needle = "\"" + key + "\"";
        int k = json.indexOf(needle);
        if (k < 0) return null;
        int colon = json.indexOf(':', k + needle.length());
        if (colon < 0) return null;
        int openQuote = json.indexOf('"', colon + 1);
        if (openQuote < 0) return null;
        StringBuilder out = new StringBuilder();
        for (int i = openQuote + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                out.append(switch (next) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'r' -> '\r';
                    case '"' -> '"';
                    case '\\' -> '\\';
                    case '/' -> '/';
                    default -> next;
                });
            } else if (c == '"') {
                return out.toString();
            } else {
                out.append(c);
            }
        }
        return null;
    }

    public static void delete(MediaConn mediaConn, String directPath, byte[] encFileHash, MediaCrypto.MediaType type) throws IOException, InterruptedException {
        if (directPath == null || directPath.isBlank() || mediaConn == null || mediaConn.hosts().isEmpty()) {
            return;
        }
        String mmsType = MMS_TYPE.get(type);
        if (mmsType == null) return;

        String path = directPath;
        int q = path.indexOf('?');
        if (q > 0) path = path.substring(0, q);

        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(encFileHash);
        String dMd = Base64.getUrlEncoder().withoutPadding().encodeToString(path.getBytes(StandardCharsets.UTF_8));
        String auth = URLEncoder.encode(mediaConn.auth(), StandardCharsets.UTF_8);

        String url = "https://" + mediaConn.hosts().get(0) + "/mms/" + mmsType + "/" + token + "?token=" + token + "&d_md=" + dMd + "&auth=" + auth;
        HttpRequest request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(15))
            .header("Origin", "https://web.whatsapp.com")
            .header("Referer", "https://web.whatsapp.com/")
            .DELETE()
            .build();
        http().send(request, HttpResponse.BodyHandlers.discarding());
    }
}
