package id.jawa.feature.pairing;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Crockford;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.HmacSha256;
import id.jawa.protocol.crypto.KeyPair25519;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * WhatsApp Shortcake (CRSC) passkey-gated companion linking.
 *
 * <p>The server drives this flow after QR or pairing-code registration on
 * passkey-gated accounts: it pushes {@code passkey_prologue_request}, the
 * account owner produces a WebAuthn assertion with their own authenticator
 * (there is no headless bypass), and the companion completes a commit-reveal
 * ECDH handshake in stanzas. The assertion itself is delegated to an
 * {@link AssertionSigner} supplied by the application.
 */
public final class PasskeyPairing {

    private static final byte[] HANDOFF_INFO =
        "shortcake-passkey-handoff-v1".getBytes(StandardCharsets.UTF_8);
    private static final long HANDOFF_TTL_MS = 5 * 60 * 1000L;

    /** Produces a WebAuthn assertion for the server's request options. */
    @FunctionalInterface
    public interface AssertionSigner {
        CompletableFuture<Assertion> sign(RequestOptions options);
    }

    public record AllowedCredential(byte[] id, String type, List<String> transports) {}

    /**
     * Server WebAuthn {@code PublicKeyCredentialRequestOptions}. The raw JSON
     * is kept verbatim so applications can hand it to a browser authenticator.
     */
    public record RequestOptions(String rawJson, byte[] challenge, String rpId,
                                 long timeout, String userVerification,
                                 List<AllowedCredential> allowCredentials) {}

    /**
     * WebAuthn assertion returned by the owner's authenticator. Byte fields
     * are raw (not base64url); {@link #toJson()} renders the wire form.
     */
    public record Assertion(byte[] credentialId, byte[] clientDataJSON,
                            byte[] authenticatorData, byte[] signature,
                            byte[] userHandle) {
        public Assertion {
            if (credentialId == null || credentialId.length == 0) {
                throw new IllegalArgumentException("credentialId is required");
            }
            if (clientDataJSON == null || authenticatorData == null || signature == null) {
                throw new IllegalArgumentException(
                    "clientDataJSON, authenticatorData and signature are required");
            }
        }

        public String toJson() {
            Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
            String id = enc.encodeToString(credentialId);
            StringBuilder sb = new StringBuilder();
            sb.append("{\"id\":\"").append(id)
              .append("\",\"rawId\":\"").append(id)
              .append("\",\"type\":\"public-key\",\"response\":{")
              .append("\"clientDataJSON\":\"").append(enc.encodeToString(clientDataJSON))
              .append("\",\"authenticatorData\":\"").append(enc.encodeToString(authenticatorData))
              .append("\",\"signature\":\"").append(enc.encodeToString(signature))
              .append("\",\"userHandle\":");
            if (userHandle == null) sb.append("null");
            else sb.append('"').append(enc.encodeToString(userHandle)).append('"');
            return sb.append("}}").toString();
        }
    }

    /** Verification code to show the user, unless handoff UX can be skipped. */
    public record Confirmation(String code, boolean skipHandoffUX) {}

    private record HandoffKey(byte[] hmac, long createdAtMs) {
        boolean valid(long nowMs) { return nowMs - createdAtMs < HANDOFF_TTL_MS; }
    }

    private KeyPair25519 ephemeralKey;
    private byte[] companionNonce;
    private String pairingRef;
    private int deviceType;
    private byte[] encryptionKey;
    private boolean skipHandoffUX;
    private HandoffKey handoffKey;

    public boolean hasSession() { return ephemeralKey != null; }

    public boolean hasEncryptionKey() { return encryptionKey != null; }

    public void clear() {
        ephemeralKey = null;
        companionNonce = null;
        pairingRef = null;
        encryptionKey = null;
        skipHandoffUX = false;
        handoffKey = null;
    }

    /**
     * Derives the handoff HMAC key from the current ADV secret. The caller
     * must rotate {@code creds.advSecretKey} right after this (matching the
     * official clients); the rotated secret is what later goes into the
     * encrypted pairing request.
     */
    public void stashHandoffKey(byte[] advSecret) {
        if (advSecret == null || advSecret.length == 0) {
            handoffKey = null;
            return;
        }
        handoffKey = new HandoffKey(
            Hkdf.derive(advSecret, null, HANDOFF_INFO, 32),
            System.currentTimeMillis());
    }

    /** Parses {@code passkey_request_options} from a notification or IQ result. */
    public static RequestOptions parseRequestOptions(BinaryNode node) {
        BinaryNode opts = node == null ? null : node.child("passkey_request_options");
        if (opts == null) {
            throw new IllegalArgumentException("missing <passkey_request_options>");
        }
        byte[] content = opts.bytesContent();
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("empty <passkey_request_options>");
        }
        return parseRequestOptionsJson(new String(content, StandardCharsets.UTF_8));
    }

    public static RequestOptions parseRequestOptionsJson(String json) {
        String challenge = jsonString(json, "challenge");
        if (challenge == null) {
            throw new IllegalArgumentException("passkey options missing challenge");
        }
        List<AllowedCredential> allowed = new ArrayList<>();
        Matcher creds = Pattern.compile(
            "\\{\\s*\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"type\"\\s*:\\s*\"([^\"]*)\"([^}]*)\\}")
            .matcher(json);
        while (creds.find()) {
            List<String> transports = new ArrayList<>();
            Matcher t = Pattern.compile("\"transports\"\\s*:\\s*\\[([^]]*)]")
                .matcher(creds.group(3));
            if (t.find()) {
                Matcher s = Pattern.compile("\"([^\"]+)\"").matcher(t.group(1));
                while (s.find()) transports.add(s.group(1));
            }
            allowed.add(new AllowedCredential(
                base64UrlDecode(creds.group(1)), creds.group(2), List.copyOf(transports)));
        }
        long timeout = 0;
        Matcher tm = Pattern.compile("\"timeout\"\\s*:\\s*(\\d+)").matcher(json);
        if (tm.find()) timeout = Long.parseLong(tm.group(1));
        return new RequestOptions(json, base64UrlDecode(challenge),
            jsonString(json, "rpId"), timeout,
            jsonString(json, "userVerification"), List.copyOf(allowed));
    }

    private static String jsonString(String json, String field) {
        Matcher m = Pattern.compile(
            "\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static byte[] base64UrlDecode(String value) {
        String padded = value;
        int rem = padded.length() % 4;
        if (rem == 2) padded += "==";
        else if (rem == 3) padded += "=";
        return Base64.getUrlDecoder().decode(padded);
    }

    public static BinaryNode buildGetRequestOptionsIq(String iqId) {
        return mdIq(iqId, "get",
            List.of(new BinaryNode("passkey_request_options", Map.of(), null)));
    }

    public static BinaryNode buildGetRefIq(String iqId) {
        return mdIq(iqId, "get", List.of(new BinaryNode("ref", Map.of(), null)));
    }

    public static String parseRef(BinaryNode iqResult) {
        BinaryNode ref = iqResult == null ? null : iqResult.child("ref");
        String value = ref == null ? null : ref.textContent();
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing <ref> in get ref response");
        }
        return value;
    }

    /**
     * Builds the {@code passkey_prologue} IQ carrying the assertion and the
     * commit-reveal prologue payload. Starts a new linking session.
     */
    public BinaryNode buildPrologueIq(String iqId, Assertion assertion, String ref) {
        return buildPrologueIq(iqId, assertion, ref,
            Wa.DeviceProps.PlatformType.CHROME.getNumber(),
            Curve25519.generateKeyPair(), Bytes.random(32));
    }

    BinaryNode buildPrologueIq(String iqId, Assertion assertion, String ref,
                               int deviceType, KeyPair25519 ephemeral, byte[] nonce) {
        if (assertion == null) throw new IllegalArgumentException("assertion is required");
        if (ref == null || ref.isBlank()) throw new IllegalArgumentException("ref is required");
        this.ephemeralKey = ephemeral;
        this.companionNonce = nonce.clone();
        this.pairingRef = ref;
        this.deviceType = deviceType;
        this.encryptionKey = null;

        byte[] ident = Wa.CompanionEphemeralIdentity.newBuilder()
            .setPublicKey(ByteString.copyFrom(ephemeral.publicKey()))
            .setDeviceType(Wa.DeviceProps.PlatformType.forNumber(deviceType))
            .setRef(ref)
            .build().toByteArray();
        byte[] commitment = sha256(Bytes.concat(ident, companionNonce));
        byte[] prologuePayload = Wa.ProloguePayload.newBuilder()
            .setCompanionEphemeralIdentity(ByteString.copyFrom(ident))
            .setCommitment(Wa.CompanionCommitment.newBuilder()
                .setHash(ByteString.copyFrom(commitment)).build())
            .build().toByteArray();

        List<BinaryNode> content = new ArrayList<>();
        content.add(new BinaryNode("credential_id", Map.of(), assertion.credentialId()));
        content.add(new BinaryNode("webauthn_assertion", Map.of(),
            assertion.toJson().getBytes(StandardCharsets.UTF_8)));
        content.add(new BinaryNode("prologue_payload", Map.of(), prologuePayload));

        HandoffKey key = handoffKey;
        handoffKey = null;
        skipHandoffUX = key != null && key.valid(System.currentTimeMillis());
        if (skipHandoffUX) {
            content.add(new BinaryNode("pairing_handoff_proof", Map.of(),
                HmacSha256.sign(key.hmac(), prologuePayload)));
        }
        return mdIq(iqId, "set",
            List.of(new BinaryNode("passkey_prologue", Map.of(), content)));
    }

    /**
     * Handles {@code crsc_continuation}: derives the session key and the
     * verification code. The caller must then send {@link #buildNonceIq}.
     */
    public Confirmation handleContinuation(BinaryNode notification) throws Exception {
        if (ephemeralKey == null) {
            throw new IllegalStateException(
                "passkey continuation without a linking session");
        }
        BinaryNode child = notification == null
            ? null : notification.child("primary_ephemeral_identity");
        byte[] content = child == null ? null : child.bytesContent();
        if (content == null) {
            throw new IllegalArgumentException("missing <primary_ephemeral_identity>");
        }
        Wa.PrimaryEphemeralIdentity primary =
            Wa.PrimaryEphemeralIdentity.parseFrom(content);
        byte[] primaryPub = primary.getPublicKey().toByteArray();
        byte[] primaryNonce = primary.getNonce().toByteArray();
        if (primaryPub.length != 32 || primaryNonce.length != 32) {
            throw new IllegalArgumentException(
                "primary ephemeral identity must carry 32-byte key and nonce");
        }
        byte[] shared = Curve25519.sharedKey(ephemeralKey.privateKey(), primaryPub);
        String salt = "Companion Pairing " + deviceType + " with ref " + pairingRef;
        encryptionKey = Hkdf.derive(shared,
            salt.getBytes(StandardCharsets.UTF_8),
            "Pairing Information Encryption Key".getBytes(StandardCharsets.UTF_8), 32);

        byte[] digest = sha256(Bytes.concat(companionNonce, primaryPub));
        byte[] codeBytes = new byte[5];
        for (int i = 0; i < codeBytes.length; i++) {
            codeBytes[i] = (byte) (primaryNonce[i] ^ digest[i]);
        }
        String encoded = Crockford.encode(codeBytes);
        String code = encoded.substring(0, 4) + "-" + encoded.substring(4);
        return new Confirmation(code, skipHandoffUX);
    }

    /** Reveals the companion nonce committed to in the prologue. */
    public BinaryNode buildNonceIq(String iqId) {
        if (companionNonce == null) {
            throw new IllegalStateException("no passkey linking session");
        }
        return mdIq(iqId, "set",
            List.of(new BinaryNode("companion_nonce", Map.of(), companionNonce.clone())));
    }

    /**
     * Builds the final {@code encrypted_pairing_request} IQ. Call only after
     * the user confirms the verification code, or immediately when
     * {@link Confirmation#skipHandoffUX()} is true.
     */
    public BinaryNode buildConfirmationIq(String iqId, AuthCreds creds) {
        if (encryptionKey == null) {
            throw new IllegalStateException(
                "passkey linking session has no encryption key yet");
        }
        byte[] request = Wa.PairingRequest.newBuilder()
            .setCompanionPublicKey(ByteString.copyFrom(creds.noiseKey.publicKey()))
            .setCompanionIdentityKey(ByteString.copyFrom(creds.signedIdentityKey.publicKey()))
            .setAdvSecret(ByteString.copyFrom(creds.advSecretKey))
            .build().toByteArray();
        byte[] iv = Bytes.random(12);
        byte[] encrypted = AesGcm.encrypt(encryptionKey, iv, request, null);
        byte[] wrapped = Wa.EncryptedPairingRequest.newBuilder()
            .setEncryptedPayload(ByteString.copyFrom(encrypted))
            .setIv(ByteString.copyFrom(iv))
            .build().toByteArray();
        return mdIq(iqId, "set",
            List.of(new BinaryNode("encrypted_pairing_request", Map.of(), wrapped)));
    }

    private static BinaryNode mdIq(String iqId, String type, List<BinaryNode> content) {
        return new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", type, "xmlns", "md", "id", iqId),
            content);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
