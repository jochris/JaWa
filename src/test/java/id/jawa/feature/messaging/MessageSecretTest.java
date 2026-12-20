package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.store.FileAuthStore;
import id.jawa.domain.store.FileMessageSecretStore;
import id.jawa.domain.store.InMemoryIdentityStore;
import id.jawa.domain.store.InMemoryMessageSecretStore;
import id.jawa.domain.store.SqliteAuthStore;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Bytes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageSecretTest {
    private static final String GROUP = "120363@g.us";
    private static final String CREATOR_PN = "628111@s.whatsapp.net";
    private static final String CREATOR_LID = "123456@lid";
    private static final String VOTER = "628222@s.whatsapp.net";
    private static final String OWN_PN = "628999@s.whatsapp.net";
    private static final String OWN_LID = "999888@lid";
    private static final byte[] SECRET = Bytes.random(32);

    private MessageSecretManager manager() {
        IdentityManager identity = new IdentityManager(new InMemoryIdentityStore());
        identity.learnLidMapping(CREATOR_LID, CREATOR_PN, LidMapping.Source.USYNC);
        return new MessageSecretManager(new InMemoryMessageSecretStore(), identity);
    }

    private Wa.Message poll() {
        return MessageEncoder.pollMessage("Makan apa?",
            List.of("Nasi", "Mie", "Sate"), 1, SECRET);
    }

    @Test
    void pollVoteRoundTripsThroughProtoPlaintext() {
        var enc = PollDecoder.encryptVote(SECRET, "POLL1", CREATOR_PN, VOTER,
            List.of("Mie"));
        assertThat(enc.encIv()).hasSize(12);
        assertThat(PollDecoder.decryptVote(enc.encPayload(), enc.encIv(), SECRET,
            "POLL1", CREATOR_PN, VOTER, List.of("Nasi", "Mie", "Sate")))
            .containsExactly("Mie");
        // Vote is bound to the voter identity.
        assertThatThrownBy(() -> PollDecoder.decryptVote(enc.encPayload(),
            enc.encIv(), SECRET, "POLL1", CREATOR_PN, CREATOR_PN,
            List.of("Mie"))).isInstanceOf(RuntimeException.class);
    }

    @Test
    void captureAndDecryptVoteResolvesOptionsAcrossLidPn() {
        MessageSecretManager manager = manager();
        assertThat(manager.capture(GROUP, CREATOR_LID, "POLL1", poll(), 100)).isTrue();

        // Voter encrypted against the PN form of the creator.
        var enc = MessageSecretCrypto.encryptPollVote(SECRET, "POLL1",
            CREATOR_PN, VOTER, List.of("Sate", "Nasi"));
        Wa.Message vote = MessageEncoder.pollVoteMessage(GROUP, CREATOR_PN,
            "POLL1", false, enc, 200);

        var addon = manager.decryptAddon(GROUP, VOTER, List.of(OWN_PN), vote);
        assertThat(addon).isPresent();
        assertThat(addon.get().kind()).isEqualTo(DecryptedAddon.Kind.POLL_VOTE);
        assertThat(addon.get().selectedOptions()).containsExactly("Sate", "Nasi");
        assertThat(addon.get().selectedOptionHashes()).hasSize(2);
    }

    @Test
    void voteOnOwnPollDecryptsWithFromMeKey() {
        MessageSecretManager manager = manager();
        manager.captureOwn(GROUP, List.of(OWN_PN, OWN_LID), "POLL2", poll(), 100);
        var enc = MessageSecretCrypto.encryptPollVote(SECRET, "POLL2",
            OWN_PN, VOTER, List.of("Nasi"));
        Wa.Message vote = MessageEncoder.pollVoteMessage(GROUP, OWN_PN,
            "POLL2", true, enc, 200);

        var addon = manager.decryptAddon(GROUP, VOTER,
            List.of(OWN_PN, OWN_LID), vote);
        assertThat(addon).isPresent();
        assertThat(addon.get().selectedOptions()).containsExactly("Nasi");
    }

    @Test
    void encReactionCommentEventAndEditDecrypt() {
        MessageSecretManager manager = manager();
        Wa.Message parent = Wa.Message.newBuilder()
            .setConversation("halo")
            .setMessageContextInfo(Wa.MessageContextInfo.newBuilder()
                .setMessageSecret(ByteString.copyFrom(SECRET)))
            .build();
        manager.capture(GROUP, CREATOR_PN, "MSG1", parent, 100);

        var reactionEnc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.ENC_REACTION, SECRET, "MSG1",
            CREATOR_PN, VOTER,
            Wa.Message.ReactionMessage.newBuilder().setText("🔥").build()
                .toByteArray());
        var reaction = manager.decryptAddon(GROUP, VOTER, List.of(OWN_PN),
            MessageEncoder.encReactionMessage(GROUP, CREATOR_PN, "MSG1",
                false, reactionEnc));
        assertThat(reaction).isPresent();
        assertThat(reaction.get().reaction().getText()).isEqualTo("🔥");

        var commentEnc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.ENC_COMMENT, SECRET, "MSG1",
            CREATOR_PN, VOTER, MessageEncoder.text("komentar").toByteArray());
        var comment = manager.decryptAddon(GROUP, VOTER, List.of(OWN_PN),
            MessageEncoder.encCommentMessage(GROUP, CREATOR_PN, "MSG1",
                false, commentEnc));
        assertThat(comment).isPresent();
        assertThat(comment.get().message().getConversation()).isEqualTo("komentar");

        var eventEnc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.EVENT_RESPONSE, SECRET, "MSG1",
            CREATOR_PN, VOTER,
            Wa.Message.EventResponseMessage.newBuilder()
                .setResponse(Wa.Message.EventResponseMessage.EventResponseType.GOING).build()
                .toByteArray());
        Wa.Message eventMsg = Wa.Message.newBuilder()
            .setEncEventResponseMessage(Wa.Message.EncEventResponseMessage.newBuilder()
                .setEventCreationMessageKey(
                    MessageEncoder.messageKey(GROUP, CREATOR_PN, "MSG1", false))
                .setEncPayload(ByteString.copyFrom(eventEnc.encPayload()))
                .setEncIv(ByteString.copyFrom(eventEnc.encIv())))
            .build();
        var event = manager.decryptAddon(GROUP, VOTER, List.of(OWN_PN), eventMsg);
        assertThat(event).isPresent();
        assertThat(event.get().eventResponse().getResponse())
            .isEqualTo(Wa.Message.EventResponseMessage.EventResponseType.GOING);

        var editEnc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.MESSAGE_EDIT, SECRET, "MSG1",
            CREATOR_PN, CREATOR_PN,
            MessageEncoder.text("halo edit").toByteArray());
        var edit = manager.decryptAddon(GROUP, CREATOR_PN, List.of(OWN_PN),
            MessageEncoder.secretEncryptedMessage(GROUP, CREATOR_PN, "MSG1",
                false,
                Wa.Message.SecretEncryptedMessage.SecretEncType.MESSAGE_EDIT,
                editEnc));
        assertThat(edit).isPresent();
        assertThat(edit.get().kind()).isEqualTo(DecryptedAddon.Kind.MESSAGE_EDIT);
        assertThat(edit.get().message().getConversation()).isEqualTo("halo edit");
    }

    @Test
    void missingSecretReturnsEmptyAndRevokeDeletes() {
        MessageSecretManager manager = manager();
        var enc = MessageSecretCrypto.encryptPollVote(SECRET, "NOPE",
            CREATOR_PN, VOTER, List.of("Nasi"));
        Wa.Message vote = MessageEncoder.pollVoteMessage(GROUP, CREATOR_PN,
            "NOPE", false, enc, 200);
        assertThat(manager.decryptAddon(GROUP, VOTER, List.of(OWN_PN), vote))
            .isEmpty();

        manager.capture(GROUP, CREATOR_PN, "POLL1", poll(), 100);
        assertThat(manager.find(GROUP, CREATOR_LID, "POLL1")).isPresent();
        assertThat(manager.deleteMessage(GROUP, "POLL1")).isEqualTo(1);
        assertThat(manager.find(GROUP, CREATOR_PN, "POLL1")).isEmpty();
    }

    @Test
    void ensureMessageSecretAddsSecretToPollOnly() {
        Wa.Message barePoll = Wa.Message.newBuilder()
            .setPollCreationMessage(Wa.Message.PollCreationMessage.newBuilder()
                .setName("x")
                .addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                    .setOptionName("a")))
            .build();
        Wa.Message ensured = MessageEncoder.ensureMessageSecret(barePoll);
        assertThat(MessageSecretManager.secretOf(ensured)).hasSize(32);
        assertThat(MessageEncoder.ensureMessageSecret(MessageEncoder.text("hi"))
            .hasMessageContextInfo()).isFalse();
    }

    @Test
    void fileAndSqliteStoresPersistSecretsWithPollMetadata(@TempDir Path dir)
            throws Exception {
        MessageSecretRecord record = new MessageSecretRecord(GROUP, CREATOR_PN,
            "POLL1", SECRET, 100, "Makan apa?", List.of("Nasi", "Mie | Sate"), 1);

        Path kv = dir.resolve("secrets.kv");
        new FileMessageSecretStore(kv).saveMessageSecret(record);
        var fileLoaded = new FileMessageSecretStore(kv).loadMessageSecrets();
        assertThat(fileLoaded).hasSize(1);
        assertThat(fileLoaded.get(0).secret()).isEqualTo(SECRET);
        assertThat(fileLoaded.get(0).pollOptions())
            .containsExactly("Nasi", "Mie | Sate");

        Path session = dir.resolve("session.kv");
        FileAuthStore fileAuth = new FileAuthStore(session);
        fileAuth.saveMessageSecret(record);
        assertThat(new FileAuthStore(session).loadMessageSecrets()).hasSize(1);

        Path db = dir.resolve("secrets.db");
        try (SqliteAuthStore sqlite = new SqliteAuthStore(db)) {
            sqlite.saveMessageSecret(record);
            assertThat(sqlite.getStats()).containsEntry("message_secrets", 1);
        }
        try (SqliteAuthStore sqlite = new SqliteAuthStore(db)) {
            var loaded = sqlite.loadMessageSecrets();
            assertThat(loaded).hasSize(1);
            assertThat(loaded.get(0).pollName()).isEqualTo("Makan apa?");
            sqlite.deleteMessageSecret(GROUP, CREATOR_PN, "POLL1");
            assertThat(sqlite.loadMessageSecrets()).isEmpty();
        }
    }

    @Test
    void managerReloadsPersistedSecrets(@TempDir Path dir) {
        Path kv = dir.resolve("secrets.kv");
        IdentityManager identity = new IdentityManager(new InMemoryIdentityStore());
        MessageSecretManager first = new MessageSecretManager(
            new FileMessageSecretStore(kv), identity);
        first.capture(GROUP, CREATOR_PN, "POLL1", poll(), 100);

        MessageSecretManager second = new MessageSecretManager(
            new FileMessageSecretStore(kv), identity);
        var found = second.find(GROUP, CREATOR_PN, "POLL1");
        assertThat(found).isPresent();
        assertThat(found.get().pollOptions())
            .containsExactly("Nasi", "Mie", "Sate");
        assertThat(second.pruneOlderThan(101)).isEqualTo(1);
        assertThat(second.size()).isZero();
    }
}
