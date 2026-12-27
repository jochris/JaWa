package id.jawa.feature.newsletter;

import id.jawa.domain.model.NewsletterMetadata;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NewsletterTest {

    @Test
    void createVarsEscapeAndEncodePicture() {
        String vars = NewsletterMex.createVars("Chan \"A\"", "line\nbreak", new byte[]{1, 2, 3});
        assertThat(vars).contains("\\\"A\\\"").contains("line\\nbreak");
        assertThat(vars).contains(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}));
        assertThat(NewsletterMex.createVars("N", null, null))
            .isEqualTo("{\"input\":{\"name\":\"N\"}}");
    }

    @Test
    void updateVarsTriStatePicture() {
        assertThat(NewsletterMex.updateVars("1@newsletter", "New", null, false, null, null))
            .doesNotContain("picture");
        assertThat(NewsletterMex.updateVars("1@newsletter", null, null, true, null, "ALL"))
            .contains("\"picture\":null")
            .contains("\"reaction_codes\":{\"value\":\"ALL\"}");
    }

    @Test
    void parseCreateEnvelopeMetadata() {
        String json = """
            {"data":{"xwa2_newsletter_create":{"id":"123@newsletter",
             "thread_metadata":{"name":{"text":"Astralune"},"description":{"text":"News"},
              "invite":"ABC123","creation_time":"1700000000","subscribers_count":42,
              "picture":{"direct_path":"/v/t61/pic.jpg"}},
             "viewer_metadata":{"role":"OWNER",
              "settings":[{"type":"MUTE_FOLLOWER_ACTIVITY","value":"ON"}]}}}}
            """;
        NewsletterMetadata meta = NewsletterMex.parseMetadata(json, null);
        assertThat(meta).isNotNull();
        assertThat(meta.id()).isEqualTo("123@newsletter");
        assertThat(meta.name()).isEqualTo("Astralune");
        assertThat(meta.inviteCode()).isEqualTo("ABC123");
        assertThat(meta.subscriberCount()).isEqualTo(42);
        assertThat(meta.role()).isEqualTo("OWNER");
        assertThat(meta.muted()).isTrue();
        assertThat(meta.pictureUrl()).isEqualTo("/v/t61/pic.jpg");
    }

    @Test
    void fetchVarsAndParseFetchEnvelopeMetadata() {
        String vars = NewsletterMex.fetchVars("123@newsletter", false);
        assertThat(vars).contains("\"fetch_pinned_messages\":false")
            .contains("\"fetch_status_metadata\":false")
            .contains("\"fetch_wamo_sub\":false")
            .contains("\"view_role\":\"GUEST\"");
        String json = """
            {"data":{"xwa2_newsletter":{"id":"123@newsletter",
             "thread_metadata":{"name":{"text":"Astralune"},"description":{"text":"News"},
              "invite":"ABC123","creation_time":"1700000000","subscribers_count":"42",
              "picture":{"direct_path":""}},
             "viewer_metadata":{"role":"OWNER",
              "settings":[{"type":"MUTE_FOLLOWER_ACTIVITY","value":"OFF"}]}}}}
            """;
        NewsletterMetadata meta = NewsletterMex.parseMetadata(json, "123@newsletter");
        assertThat(meta).isNotNull();
        assertThat(meta.name()).isEqualTo("Astralune");
        assertThat(meta.description()).isEqualTo("News");
        assertThat(meta.inviteCode()).isEqualTo("ABC123");
        assertThat(meta.creationTime()).isEqualTo(1700000000L);
        assertThat(meta.subscriberCount()).isEqualTo(42);
        assertThat(meta.role()).isEqualTo("OWNER");
        assertThat(meta.muted()).isFalse();
        assertThat(meta.pictureUrl()).isNull();
        assertThat(NewsletterMex.parseMetadata(
            "{\"data\":null,\"errors\":[{\"message\":\"Bad Request\"}]}",
            "123@newsletter")).isNull();
    }

    @Test
    void parseFollowersAdminAndInvites() {
        String followers = """
            {"xwa2_newsletter_followers":{"followers":{"edges":[
              {"role":"ADMIN","follow_time":"1700000000",
               "node":{"id":"111@lid","display_name":"Nathan","pn":"62812@s.whatsapp.net"},
               "admin_profile":{"name":"Admin Nath"}},
              {"role":"SUBSCRIBER","node":{"id":"222@lid"}}]}}}
            """;
        var list = NewsletterMex.parseFollowers(followers);
        assertThat(list).hasSize(2);
        assertThat(list.get(0).role()).isEqualTo("ADMIN");
        assertThat(list.get(0).phoneJid()).isEqualTo("62812@s.whatsapp.net");
        assertThat(list.get(0).adminProfileName()).isEqualTo("Admin Nath");

        String admin = """
            {"xwa2_newsletter_admin":{"admin_count":3,
             "capabilities":["CREATE","DELETE"],
             "admin_profile":{"name":"Nath","picture":{"direct_path":"/p.jpg"}},
             "pending_admin_invites":[{"user":{"id":"333@lid"}}]}}
            """;
        assertThat(NewsletterMex.parseAdminInfo(admin).adminCount()).isEqualTo(3);
        assertThat(NewsletterMex.parseAdminCapabilities(admin)).containsExactly("CREATE", "DELETE");
        assertThat(NewsletterMex.parsePendingInvites(admin)).containsExactly("333@lid");

        String invite = """
            {"xwa2_newsletter_admin_invite_create":{"id":"inv1","invite_expiration_time":"1700009999"}}
            """;
        assertThat(NewsletterMex.parseAdminInvite(invite).inviteId()).isEqualTo("inv1");
        assertThat(NewsletterMex.parseAdminInvite(invite).expirationTime()).isEqualTo(1700009999L);
    }

    @Test
    void parsePollVotersAndReactionSenders() {
        String voters = """
            {"voter_list":{"votes":[{"vote_hash":"aGFzaA==","voter_list":{"edges":[
              {"action_time":"1700000000000000","node":{"id":"111@lid"}}]}}]}}
            """;
        var map = NewsletterMex.parsePollVoters(voters);
        assertThat(map.get("aGFzaA==")).hasSize(1);
        assertThat(map.get("aGFzaA==").get(0).voteTime()).isEqualTo(1700000000L);

        String reactions = """
            {"xwa2_newsletters_reaction_sender_list":{"reactions":[
              {"reaction_code":"🔥","sender_list":{"edges":[{"node":{"id":"111@lid"}}]}}]}}
            """;
        assertThat(NewsletterMex.parseReactionSenders(reactions).get("🔥"))
            .containsExactly("111@lid");
    }

    @Test
    void pollCreationAndVoteStanzas() {
        Wa.Message poll = MessageEncoder.pollMessage("Pilih", List.of("A", "B"), 1);
        BinaryNode node = NewsletterStanzas.messageNode("1@newsletter", "MID1", poll, null);
        assertThat(node.attr("type")).isEqualTo("poll");
        assertThat(node.child("meta").attr("polltype")).isEqualTo("creation");
        assertThat(node.child("plaintext").bytesContent()).isNotEmpty();

        BinaryNode vote = NewsletterStanzas.pollVoteNode("1@newsletter", "MID2", 99L,
            NewsletterStanzas.voteHashes(List.of("A")));
        assertThat(vote.attr("type")).isEqualTo("poll");
        assertThat(vote.attr("server_id")).isEqualTo("99");
        assertThat(vote.child("meta").attr("polltype")).isEqualTo("vote");
        assertThat(vote.child("votes").children("vote")).hasSize(1);
        assertThat(vote.child("votes").children("vote").get(0).bytesContent())
            .isEqualTo(NewsletterStanzas.voteHash("A"));

        assertThatThrownBy(() -> NewsletterStanzas.pollVoteNode(
            "1@newsletter", "MID3", 99L, List.of()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NewsletterStanzas.editNode("1@newsletter", "MID1", poll))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mediaStanzaUsesPlaintextMediaTypeAndHandle() {
        Wa.Message image = MessageEncoder.imageMessage(
            "https://mmg.whatsapp.net/x", "/v/t62/x.jpg",
            null, new byte[32], null, 1234, "image/jpeg", "cap");
        assertThat(image.getImageMessage().getMediaKey().isEmpty()).isTrue();
        assertThat(image.getImageMessage().getFileEncSha256().isEmpty()).isTrue();

        BinaryNode node = NewsletterStanzas.messageNode("1@newsletter", "MID1", image, "handle-1");
        assertThat(node.attr("type")).isEqualTo("media");
        assertThat(node.attr("media_id")).isEqualTo("handle-1");
        assertThat(node.child("plaintext").attr("mediatype")).isEqualTo("image");

        Wa.Message encrypted = MessageEncoder.imageMessage(
            "https://mmg.whatsapp.net/x", "/v/t62/x.jpg",
            new byte[32], new byte[32], new byte[32], 1234, "image/jpeg", null);
        assertThat(encrypted.getImageMessage().getMediaKey().size()).isEqualTo(32);
        assertThat(encrypted.getImageMessage().getFileEncSha256().size()).isEqualTo(32);
    }

    @Test
    void editRevokeReactionStanzas() {
        BinaryNode edit = NewsletterStanzas.editNode("1@newsletter", "MID1",
            MessageEncoder.text("baru"));
        assertThat(edit.attr("edit")).isEqualTo("3");
        assertThat(edit.attr("id")).isEqualTo("MID1");

        BinaryNode revoke = NewsletterStanzas.revokeNode("1@newsletter", "MID1");
        assertThat(revoke.attr("edit")).isEqualTo("8");

        BinaryNode react = NewsletterStanzas.reactionNode("1@newsletter", "MID2", "42", "🔥");
        assertThat(react.attr("server_id")).isEqualTo("42");
        assertThat(react.child("reaction").attr("code")).isEqualTo("🔥");

        BinaryNode unreact = NewsletterStanzas.reactionNode("1@newsletter", "MID3", "42", "");
        assertThat(unreact.attr("edit")).isEqualTo("7");
    }

    @Test
    void newsletterMediaUploadPaths() {
        assertThat(MediaUploader.newsletterUploadPath("image"))
            .isEqualTo("/newsletter/newsletter-image");
        assertThat(MediaUploader.newsletterUploadPath("ptt"))
            .isEqualTo("/newsletter/newsletter-ptt");
        assertThat(MediaUploader.newsletterUploadPath("sticker-pack"))
            .isEqualTo("/newsletter/newsletter-sticker-pack");
        assertThatThrownBy(() -> MediaUploader.newsletterUploadPath("bogus"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
