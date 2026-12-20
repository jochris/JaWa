package id.jawa.feature.pairing;

import id.jawa.domain.model.AuthCreds;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.HmacSha256;
import id.jawa.protocol.crypto.KeyPair25519;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasskeyPairingTest {

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static PasskeyPairing.Assertion assertion() {
        return new PasskeyPairing.Assertion(
            Bytes.random(16), "{\"type\":\"webauthn.get\"}".getBytes(StandardCharsets.UTF_8),
            Bytes.random(37), Bytes.random(64), null);
    }

    @Test
    void parsesRequestOptions() {
        byte[] challenge = Bytes.random(32);
        byte[] credId = Bytes.random(16);
        String json = "{\"challenge\":\"" + b64(challenge) + "\",\"timeout\":60000,"
            + "\"rpId\":\"whatsapp.com\",\"allowCredentials\":[{\"id\":\"" + b64(credId)
            + "\",\"type\":\"public-key\",\"transports\":[\"internal\",\"hybrid\"]}],"
            + "\"userVerification\":\"required\"}";
        BinaryNode node = new BinaryNode("notification",
            Map.of("type", "passkey_prologue_request", "from", "s.whatsapp.net"),
            List.of(new BinaryNode("passkey_request_options", Map.of(),
                json.getBytes(StandardCharsets.UTF_8))));

        var options = PasskeyPairing.parseRequestOptions(node);
        assertThat(options.challenge()).isEqualTo(challenge);
        assertThat(options.rpId()).isEqualTo("whatsapp.com");
        assertThat(options.timeout()).isEqualTo(60000);
        assertThat(options.userVerification()).isEqualTo("required");
        assertThat(options.allowCredentials()).hasSize(1);
        assertThat(options.allowCredentials().get(0).id()).isEqualTo(credId);
        assertThat(options.allowCredentials().get(0).transports())
            .containsExactly("internal", "hybrid");
    }

    @Test
    void assertionJsonIsWebAuthnWireForm() {
        var a = assertion();
        String json = a.toJson();
        assertThat(json).contains("\"id\":\"" + b64(a.credentialId()) + "\"");
        assertThat(json).contains("\"rawId\":\"" + b64(a.credentialId()) + "\"");
        assertThat(json).contains("\"type\":\"public-key\"");
        assertThat(json).contains("\"userHandle\":null");
    }

    @Test
    void prologueCarriesCommitmentAndHandoffProof() throws Exception {
        PasskeyPairing pairing = new PasskeyPairing();
        byte[] advSecret = Bytes.random(32);
        pairing.stashHandoffKey(advSecret);
        KeyPair25519 ephemeral = Curve25519.generateKeyPair();
        byte[] nonce = Bytes.random(32);
        var a = assertion();

        BinaryNode iq = pairing.buildPrologueIq("iq1", a, "ref-123",
            Wa.DeviceProps.PlatformType.CHROME.getNumber(), ephemeral, nonce);

        assertThat(iq.attr("xmlns")).isEqualTo("md");
        assertThat(iq.attr("type")).isEqualTo("set");
        BinaryNode prologue = iq.child("passkey_prologue");
        assertThat(prologue).isNotNull();
        assertThat(prologue.child("credential_id").bytesContent())
            .isEqualTo(a.credentialId());
        assertThat(new String(prologue.child("webauthn_assertion").bytesContent(),
            StandardCharsets.UTF_8)).isEqualTo(a.toJson());

        byte[] payload = prologue.child("prologue_payload").bytesContent();
        Wa.ProloguePayload parsed = Wa.ProloguePayload.parseFrom(payload);
        Wa.CompanionEphemeralIdentity ident = Wa.CompanionEphemeralIdentity.parseFrom(
            parsed.getCompanionEphemeralIdentity());
        assertThat(ident.getPublicKey().toByteArray()).isEqualTo(ephemeral.publicKey());
        assertThat(ident.getRef()).isEqualTo("ref-123");
        byte[] expectedCommitment = MessageDigest.getInstance("SHA-256").digest(
            Bytes.concat(parsed.getCompanionEphemeralIdentity().toByteArray(), nonce));
        assertThat(parsed.getCommitment().getHash().toByteArray())
            .isEqualTo(expectedCommitment);

        byte[] handoffKey = Hkdf.derive(advSecret, null,
            "shortcake-passkey-handoff-v1".getBytes(StandardCharsets.UTF_8), 32);
        assertThat(prologue.child("pairing_handoff_proof").bytesContent())
            .isEqualTo(HmacSha256.sign(handoffKey, payload));
    }

    @Test
    void continuationDerivesCodeAndConfirmationDecrypts() throws Exception {
        PasskeyPairing pairing = new PasskeyPairing();
        pairing.stashHandoffKey(Bytes.random(32));
        KeyPair25519 companion = Curve25519.generateKeyPair();
        byte[] companionNonce = Bytes.random(32);
        pairing.buildPrologueIq("iq1", assertion(), "ref-xyz",
            Wa.DeviceProps.PlatformType.CHROME.getNumber(), companion, companionNonce);

        KeyPair25519 primary = Curve25519.generateKeyPair();
        byte[] primaryNonce = Bytes.random(32);
        byte[] primaryIdent = Wa.PrimaryEphemeralIdentity.newBuilder()
            .setPublicKey(com.google.protobuf.ByteString.copyFrom(primary.publicKey()))
            .setNonce(com.google.protobuf.ByteString.copyFrom(primaryNonce))
            .build().toByteArray();
        BinaryNode notification = new BinaryNode("notification",
            Map.of("type", "crsc_continuation", "from", "s.whatsapp.net"),
            List.of(new BinaryNode("primary_ephemeral_identity", Map.of(), primaryIdent)));

        var confirmation = pairing.handleContinuation(notification);
        assertThat(confirmation.skipHandoffUX()).isTrue();
        assertThat(confirmation.code()).matches("[0-9A-Z]{4}-[0-9A-Z]{4}");
        assertThat(pairing.buildNonceIq("iq2").child("companion_nonce").bytesContent())
            .isEqualTo(companionNonce);

        AuthCreds creds = AuthCreds.generate();
        BinaryNode iq = pairing.buildConfirmationIq("iq3", creds);
        byte[] wrapped = iq.child("encrypted_pairing_request").bytesContent();
        Wa.EncryptedPairingRequest encrypted = Wa.EncryptedPairingRequest.parseFrom(wrapped);

        byte[] shared = Curve25519.sharedKey(primary.privateKey(), companion.publicKey());
        byte[] key = Hkdf.derive(shared,
            "Companion Pairing 1 with ref ref-xyz".getBytes(StandardCharsets.UTF_8),
            "Pairing Information Encryption Key".getBytes(StandardCharsets.UTF_8), 32);
        byte[] plain = AesGcm.decrypt(key, encrypted.getIv().toByteArray(),
            encrypted.getEncryptedPayload().toByteArray(), null);
        Wa.PairingRequest request = Wa.PairingRequest.parseFrom(plain);
        assertThat(request.getCompanionPublicKey().toByteArray())
            .isEqualTo(creds.noiseKey.publicKey());
        assertThat(request.getCompanionIdentityKey().toByteArray())
            .isEqualTo(creds.signedIdentityKey.publicKey());
        assertThat(request.getAdvSecret().toByteArray()).isEqualTo(creds.advSecretKey);
    }

    @Test
    void continuationWithoutSessionFails() {
        PasskeyPairing pairing = new PasskeyPairing();
        BinaryNode notification = new BinaryNode("notification", Map.of(),
            List.of(new BinaryNode("primary_ephemeral_identity", Map.of(), new byte[0])));
        assertThatThrownBy(() -> pairing.handleContinuation(notification))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refIqAndParse() {
        BinaryNode iq = PasskeyPairing.buildGetRefIq("iq9");
        assertThat(iq.child("ref")).isNotNull();
        BinaryNode result = new BinaryNode("iq", Map.of("type", "result"),
            List.of(new BinaryNode("ref", Map.of(), "abc123")));
        assertThat(PasskeyPairing.parseRef(result)).isEqualTo("abc123");
    }
}
