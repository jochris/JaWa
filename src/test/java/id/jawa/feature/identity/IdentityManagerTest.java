package id.jawa.feature.identity;

import id.jawa.domain.model.LidMapping;
import id.jawa.domain.store.FileIdentityStore;
import id.jawa.domain.store.InMemoryIdentityStore;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityManagerTest {
    private static final String LID = "123456789@lid";
    private static final String PN = "628111@s.whatsapp.net";
    private static final String OTHER_PN = "628222@s.whatsapp.net";

    @Test
    void untrustedStanzaCannotCreateMapping() {
        IdentityManager manager = new IdentityManager(new InMemoryIdentityStore());
        assertThat(manager.learnLidMapping(LID, PN, LidMapping.Source.UNTRUSTED_STANZA)).isFalse();
        assertThat(manager.pnForLid(LID)).isEmpty();
    }

    @Test
    void authenticatedHintCannotPoisonExistingMapping() {
        IdentityManager manager = new IdentityManager(new InMemoryIdentityStore());
        assertThat(manager.learnLidMapping(LID, PN, LidMapping.Source.USYNC)).isTrue();
        assertThat(manager.learnLidMapping(LID, OTHER_PN,
            LidMapping.Source.AUTHENTICATED_MESSAGE)).isFalse();
        assertThat(manager.pnForLid(LID)).contains(PN);
        assertThat(manager.learnLidMapping(LID, OTHER_PN, LidMapping.Source.USYNC)).isTrue();
        assertThat(manager.pnForLid(LID)).contains(OTHER_PN);
        assertThat(manager.lidForPn(PN)).isEmpty();
    }

    @Test
    void mappingAndTokenPersistAndMigrateToLidKey(@TempDir Path dir) {
        Path file = dir.resolve("identity.kv");
        long now = 1_800_000_000L;
        IdentityManager first = new IdentityManager(new FileIdentityStore(file));
        assertThat(first.storePrivacyToken(PN, new byte[]{1, 2, 3}, now)).isTrue();
        assertThat(first.learnLidMapping(LID, PN, LidMapping.Source.USYNC, now)).isTrue();

        IdentityManager second = new IdentityManager(new FileIdentityStore(file));
        assertThat(second.pnForLid(LID)).contains(PN);
        assertThat(second.lidForPn(PN)).contains(LID);
        assertThat(second.validPrivacyToken(PN, now)).isPresent();
        assertThat(second.validPrivacyToken(PN, now).orElseThrow().jid()).isEqualTo(LID);
        assertThat(second.validPrivacyToken(LID, now).orElseThrow().token())
            .containsExactly((byte) 1, (byte) 2, (byte) 3);
    }

    @Test
    void tokenExpiryIssuanceBucketAndPruning() {
        IdentityManager manager = new IdentityManager(new InMemoryIdentityStore());
        long bucket = IdentityManager.TC_TOKEN_BUCKET_SECONDS;
        long issued = bucket * 100;
        assertThat(manager.storePrivacyToken(PN, new byte[]{9}, issued)).isTrue();
        assertThat(manager.recordTokenIssuance(PN, issued)).isTrue();
        assertThat(manager.shouldIssuePrivacyToken(PN, issued + bucket - 1)).isFalse();
        assertThat(manager.shouldIssuePrivacyToken(PN, issued + bucket)).isTrue();
        assertThat(manager.validPrivacyToken(PN, issued + bucket * 3)).isPresent();
        assertThat(manager.validPrivacyToken(PN, issued + bucket * 4)).isEmpty();
        assertThat(manager.pruneExpiredPrivacyTokens(issued + bucket * 4)).isEqualTo(1);
    }

    @Test
    void olderTokenDoesNotReplaceNewerToken() {
        IdentityManager manager = new IdentityManager(new InMemoryIdentityStore());
        long now = 1_800_000_000L;
        assertThat(manager.storePrivacyToken(PN, new byte[]{2}, now)).isTrue();
        assertThat(manager.storePrivacyToken(PN, new byte[]{1}, now - 10)).isFalse();
        assertThat(manager.validPrivacyToken(PN, now).orElseThrow().token())
            .containsExactly((byte) 2);
    }

    @Test
    void privacyTokenNotificationAndIssueIqShapes() {
        BinaryNode notification = new BinaryNode("notification", Map.of(
            "type", "privacy_token", "from", PN, "sender_lid", LID, "t", "1800000000"),
            List.of(new BinaryNode("tokens", Map.of(), List.of(
                new BinaryNode("token", Map.of("type", "trusted_contact", "t", "1800000000"),
                    new byte[]{4, 5})))));
        var received = PrivacyTokenStanzas.parseNotification(notification);
        assertThat(received).hasSize(1);
        assertThat(received.get(0).jid()).isEqualTo(LID);
        assertThat(received.get(0).token()).containsExactly((byte) 4, (byte) 5);

        BinaryNode iq = PrivacyTokenStanzas.issueIq("iq1", List.of(LID),
            1_800_000_000L, jid -> PN);
        assertThat(iq.attrs()).containsEntry("xmlns", "privacy")
            .containsEntry("type", "set");
        BinaryNode token = iq.child("tokens").child("token");
        assertThat(token.attrs()).containsEntry("jid", PN)
            .containsEntry("type", "trusted_contact")
            .containsEntry("t", "1800000000");
    }
}
