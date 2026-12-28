package id.jawa.feature.signal;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.KyberPreKey;
import id.jawa.domain.store.FileSessionStorage;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.KeyPair25519;
import org.junit.jupiter.api.Test;
import org.whispersystems.libsignal.IdentityKey;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.state.PreKeyBundle;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PqxdhTest {

    private record Party(AuthCreds creds, FileSessionStorage sessions,
                         KyberPreKeyStore kyber, Jid jid) {}

    private Party party(Path dir, String user) {
        AuthCreds creds = AuthCreds.generate();
        KyberPreKeyStore kyber = new KyberPreKeyStore(dir.resolve(user));
        kyber.ensureKeys(creds.signedIdentityKey.privateKey(), 3);
        return new Party(creds, new FileSessionStorage(dir.resolve(user + "-sessions")),
            kyber, Jid.parse(user + ":1@lid"));
    }

    private PqxdhSession.RemoteBundle bundleOf(Party party, KeyPair25519 oneTime) {
        KyberPreKey kyber = party.kyber().oneTimeKeys().get(0);
        return new PqxdhSession.RemoteBundle(
            party.creds().registrationId,
            party.creds().signedIdentityKey.publicKey(),
            party.creds().signedPreKey.keyId(),
            party.creds().signedPreKey.keyPair().publicKey(),
            party.creds().signedPreKey.signature(),
            oneTime == null ? null : 77,
            oneTime == null ? null : oneTime.publicKey(),
            kyber.keyId(), kyber.publicKey(), kyber.signature());
    }

    @Test
    void mlKemSizesAndRoundtrip() {
        MlKem1024.KeyPair pair = MlKem1024.generateKeyPair();
        assertThat(pair.publicKey()).hasSize(1568);
        assertThat(pair.privateKey()).hasSize(3168);
        MlKem1024.Encapsulation enc = MlKem1024.encapsulate(pair.publicKey());
        assertThat(enc.ciphertext()).hasSize(1568);
        assertThat(enc.sharedSecret()).hasSize(32);
        assertThat(MlKem1024.decapsulate(pair.privateKey(), enc.ciphertext()))
            .isEqualTo(enc.sharedSecret());
    }

    @Test
    void kyberStorePersistsAndConsumesOneTime(@TempDir Path dir) {
        AuthCreds creds = AuthCreds.generate();
        KyberPreKeyStore store = new KyberPreKeyStore(dir);
        store.ensureKeys(creds.signedIdentityKey.privateKey(), 2);
        assertThat(store.latestLastResort()).isNotNull();
        assertThat(store.oneTimeCount()).isEqualTo(2);
        KyberPreKey oneTime = store.oneTimeKeys().get(0);
        assertThat(Curve25519.verify(creds.signedIdentityKey.publicKey(),
            oneTime.publicKey(), oneTime.signature())).isTrue();

        KyberPreKeyStore reloaded = new KyberPreKeyStore(dir);
        assertThat(reloaded.oneTimeCount()).isEqualTo(2);
        assertThat(reloaded.consume(oneTime.keyId())).isNotNull();
        assertThat(reloaded.get(oneTime.keyId())).isNull();
        KyberPreKey lastResort = reloaded.latestLastResort();
        assertThat(reloaded.consume(lastResort.keyId())).isNotNull();
        assertThat(reloaded.get(lastResort.keyId())).isNotNull();
    }

    @Test
    void pqSessionRoundtripBothDirections(@TempDir Path dir) {
        Party alice = party(dir, "111");
        Party bob = party(dir, "222");
        KeyPair25519 bobOneTime = Curve25519.generateKeyPair();

        PqxdhSession.installOutgoing(alice.sessions(), alice.creds(), bob.jid(),
            bundleOf(bob, bobOneTime));
        PqxdhSession.Encrypted first = PqxdhSession.encrypt(alice.sessions(), bob.jid(),
            "halo pq".getBytes(StandardCharsets.UTF_8));
        assertThat(first.type()).isEqualTo("pkmsg");
        assertThat(first.ciphertext()[0] & 0xff).isEqualTo(0x44);

        byte[] plain = PqxdhSession.decrypt(bob.sessions(), bob.creds(), bob.kyber(),
            id -> id == 77 ? bobOneTime : null, alice.jid(), first.type(),
            first.ciphertext());
        assertThat(new String(plain, StandardCharsets.UTF_8)).isEqualTo("halo pq");
        assertThat(bob.kyber().oneTimeCount()).isEqualTo(2);

        PqxdhSession.Encrypted reply = PqxdhSession.encrypt(bob.sessions(), alice.jid(),
            "balas pq".getBytes(StandardCharsets.UTF_8));
        assertThat(reply.type()).isEqualTo("msg");
        byte[] replyPlain = PqxdhSession.decrypt(alice.sessions(), alice.creds(),
            alice.kyber(), id -> null, bob.jid(), reply.type(), reply.ciphertext());
        assertThat(new String(replyPlain, StandardCharsets.UTF_8)).isEqualTo("balas pq");

        PqxdhSession.Encrypted second = PqxdhSession.encrypt(alice.sessions(), bob.jid(),
            "kedua".getBytes(StandardCharsets.UTF_8));
        assertThat(second.type()).isEqualTo("msg");
        byte[] secondPlain = PqxdhSession.decrypt(bob.sessions(), bob.creds(), bob.kyber(),
            id -> null, alice.jid(), second.type(), second.ciphertext());
        assertThat(new String(secondPlain, StandardCharsets.UTF_8)).isEqualTo("kedua");
    }

    @Test
    void pqSessionWithoutOneTimePreKey(@TempDir Path dir) {
        Party alice = party(dir, "111");
        Party bob = party(dir, "222");
        PqxdhSession.installOutgoing(alice.sessions(), alice.creds(), bob.jid(),
            bundleOf(bob, null));
        PqxdhSession.Encrypted first = PqxdhSession.encrypt(alice.sessions(), bob.jid(),
            "tanpa otk".getBytes(StandardCharsets.UTF_8));
        byte[] plain = PqxdhSession.decrypt(bob.sessions(), bob.creds(), bob.kyber(),
            id -> null, alice.jid(), first.type(), first.ciphertext());
        assertThat(new String(plain, StandardCharsets.UTF_8)).isEqualTo("tanpa otk");
    }

    @Test
    void tamperedCiphertextRejected(@TempDir Path dir) {
        Party alice = party(dir, "111");
        Party bob = party(dir, "222");
        PqxdhSession.installOutgoing(alice.sessions(), alice.creds(), bob.jid(),
            bundleOf(bob, null));
        PqxdhSession.Encrypted first = PqxdhSession.encrypt(alice.sessions(), bob.jid(),
            "asli".getBytes(StandardCharsets.UTF_8));
        byte[] tampered = first.ciphertext().clone();
        tampered[tampered.length - 20] ^= 1;
        assertThatThrownBy(() -> PqxdhSession.decrypt(bob.sessions(), bob.creds(),
            bob.kyber(), id -> null, alice.jid(), first.type(), tampered))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void kyberUploadStanzasShape(@TempDir Path dir) {
        Party bob = party(dir, "222");
        BinaryNode set = PreKeyManager.buildKyberSetStanza("iq1",
            bob.kyber().oneTimeKeys(), bob.kyber().latestLastResort());
        assertThat(set.child("pq_last_resort_key")).isNotNull();
        assertThat(set.child("pq_list").childrenList()).hasSize(3);
        BinaryNode key = set.child("pq_list").childrenList().get(0);
        assertThat(key.child("value").bytesContent()).hasSize(1568);
        assertThat(key.child("signature").bytesContent()).hasSize(64);
        assertThat(key.child("id").bytesContent()).hasSize(3);

        BinaryNode add = PreKeyManager.buildKyberAddStanza("iq2",
            List.of(bob.kyber().oneTimeKeys().get(0)));
        assertThat(add.child("op").attr("mode")).isEqualTo("add");
        assertThat(add.child("pq_list").childrenList()).hasSize(1);
    }

    @Test
    void bundleFetchRequestsPqAndParsesPqKey(@TempDir Path dir) {
        Party bob = party(dir, "222");
        BinaryNode fetch = PreKeyBundleFetcher.buildFetchStanza("iq1",
            List.of("222:1@lid"));
        assertThat(fetch.child("key").attr("pqsupport")).isEqualTo("true");

        KyberPreKey kyber = bob.kyber().oneTimeKeys().get(0);
        BinaryNode user = new BinaryNode("user",
            java.util.Map.of("jid", "222:1@lid"), List.of(
                new BinaryNode("registration", java.util.Map.of(),
                    new byte[] {0, 0, 0, 7}),
                new BinaryNode("identity", java.util.Map.of(),
                    bob.creds().signedIdentityKey.publicKey()),
                new BinaryNode("skey", java.util.Map.of(), List.of(
                    new BinaryNode("id", java.util.Map.of(), new byte[] {0, 0, 1}),
                    new BinaryNode("value", java.util.Map.of(),
                        bob.creds().signedPreKey.keyPair().publicKey()),
                    new BinaryNode("signature", java.util.Map.of(),
                        bob.creds().signedPreKey.signature()))),
                new BinaryNode("pqkey", java.util.Map.of(), List.of(
                    new BinaryNode("id", java.util.Map.of(),
                        new byte[] {0, 0, (byte) kyber.keyId()}),
                    new BinaryNode("value", java.util.Map.of(), kyber.publicKey()),
                    new BinaryNode("signature", java.util.Map.of(), kyber.signature())))));
        BinaryNode resp = new BinaryNode("iq", java.util.Map.of("type", "result"),
            List.of(new BinaryNode("list", java.util.Map.of(), List.of(user))));
        var bundles = PreKeyBundleFetcher.parseResponse(resp);
        assertThat(bundles).hasSize(1);
        assertThat(bundles.get(0).hasKyberPreKey()).isTrue();
        assertThat(bundles.get(0).kyberPreKeyId()).isEqualTo(kyber.keyId());
    }

    @Test
    void incomingPqMessageIsDecodedAndFlagged(@TempDir Path dir) throws Exception {
        Party alice = party(dir, "111");
        Party bob = party(dir, "222");
        PqxdhSession.installOutgoing(alice.sessions(), alice.creds(), bob.jid(),
            bundleOf(bob, null));
        Wa.Message message = Wa.Message.newBuilder()
            .setConversation("halo dari pq")
            .build();
        PqxdhSession.Encrypted encrypted = PqxdhSession.encrypt(
            alice.sessions(), bob.jid(), MessageEncoder.encode(message));
        BinaryNode stanza = new BinaryNode("message",
            Map.of("id", "PQ-IN-1", "from", "111:1@lid", "t", "1700000000"),
            List.of(new BinaryNode("enc",
                Map.of("type", encrypted.type(), "session_type", "pq"),
                encrypted.ciphertext())));
        MessageReceiver.Decoded decoded = MessageReceiver.decode(stanza,
            new JaWaProtocolStore(bob.creds(), bob.sessions()),
            new InMemorySenderKeyStore(),
            new MessageReceiver.PqContext(bob.creds(), bob.kyber()));
        assertThat(decoded.text()).isEqualTo("halo dari pq");
        assertThat(decoded.pq()).isTrue();
        assertThat(decoded.withMessage(message, "halo dari pq", 1700000000L).pq())
            .isTrue();
        assertThat(decoded.withAddon(null).pq()).isTrue();
    }

    @Test
    void installAllKeepsClassicBesidePq(@TempDir Path dir) throws Exception {
        Party alice = party(dir, "111");
        Party bob = party(dir, "222");
        KeyPair25519 oneTime = Curve25519.generateKeyPair();
        KyberPreKey kyber = bob.kyber().oneTimeKeys().get(0);
        PreKeyBundle bundle = new PreKeyBundle(
            bob.creds().registrationId, bob.jid().device(), 77,
            Curve.decodePoint(Curve25519.prependType(oneTime.publicKey()), 0),
            bob.creds().signedPreKey.keyId(),
            Curve.decodePoint(Curve25519.prependType(
                bob.creds().signedPreKey.keyPair().publicKey()), 0),
            bob.creds().signedPreKey.signature(),
            new IdentityKey(Curve.decodePoint(Curve25519.prependType(
                bob.creds().signedIdentityKey.publicKey()), 0)));
        JaWaProtocolStore store = new JaWaProtocolStore(alice.creds(), alice.sessions());
        var installed = SessionBootstrap.installAll(store, alice.creds(), List.of(
            new PreKeyBundleFetcher.FetchedBundle(bob.jid(), bundle,
                kyber.keyId(), kyber.publicKey(), kyber.signature())));
        assertThat(installed).hasSize(2);
        assertThat(PqxdhSession.hasSession(alice.sessions(), bob.jid())).isTrue();
        assertThat(store.containsSession(SessionBootstrap.addressFor(bob.jid())))
            .isTrue();
        byte[] pqBefore = alice.sessions().getBytes(PqxdhSession.addressFor(bob.jid()));
        SessionBootstrap.installAll(store, alice.creds(), List.of(
            new PreKeyBundleFetcher.FetchedBundle(bob.jid(), bundle,
                kyber.keyId(), kyber.publicKey(), kyber.signature())));
        assertThat(alice.sessions().getBytes(PqxdhSession.addressFor(bob.jid())))
            .isEqualTo(pqBefore);
    }
}
