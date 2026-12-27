package id.jawa.feature.business;

import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import com.google.protobuf.ByteString;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.media.MediaUploader;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BusinessTest {

    @Test
    void catalogVarsStringifyNumericsAndCursor() {
        String vars = CatalogMex.catalogVars("123@lid", 10, null);
        assertThat(vars).contains("\"jid\":\"123@lid\"")
            .contains("\"limit\":\"10\"")
            .contains("\"allow_shop_source\":\"ALLOWSHOPSOURCE_TRUE\"")
            .doesNotContain("\"after\"");
        assertThat(CatalogMex.catalogVars("123@lid", 5, "cur1"))
            .contains("\"after\":\"cur1\"");
        assertThat(CatalogMex.collectionsVars("123@lid", 51, null))
            .contains("\"biz_jid\":\"123@lid\"")
            .contains("\"collection_limit\":\"51\"")
            .contains("\"item_limit\":\"51\"");
        assertThat(CatalogMex.productVars("123@lid", "p1"))
            .contains("\"product_id\":\"p1\"");
    }

    @Test
    void parseCatalogProductsAndPaging() {
        String json = """
            {"data":{"xwa_product_catalog_get_product_catalog":{"product_catalog":{
              "paging":{"after":"next1","before":"prev1"},
              "products":[
                {"id":"p1","name":"Kopi","description":"Enak","price":"15000000",
                 "currency":"IDR","retailer_id":"SKU1","url":"https://example.com/p1",
                 "is_hidden":"ISHIDDEN_FALSE","product_availability":"in_stock",
                 "status_info":{"status":"APPROVED"},
                 "media":{"images":[{"id":"i1","original_image_url":"https://img/o.jpg",
                                      "request_image_url":"https://img/r.jpg"}]}},
                {"id":"p2","name":"Teh","price":"5000000","currency":"IDR",
                 "is_hidden":"ISHIDDEN_TRUE"}
              ]}}}}
            """;
        Catalog catalog = CatalogMex.parseCatalog(json);
        assertThat(catalog.nextPageCursor()).isEqualTo("next1");
        assertThat(catalog.products()).hasSize(2);
        CatalogProduct kopi = catalog.products().get(0);
        assertThat(kopi.name()).isEqualTo("Kopi");
        assertThat(kopi.price()).isEqualTo(15_000_000L);
        assertThat(kopi.hidden()).isFalse();
        assertThat(kopi.imageUrls()).containsExactly("https://img/r.jpg");
        assertThat(kopi.reviewStatus()).isEqualTo("APPROVED");
        assertThat(catalog.products().get(1).hidden()).isTrue();
    }

    @Test
    void parseCollectionsAndSingleProduct() {
        String json = """
            {"xwa_product_catalog_get_collections":{"collections":[
              {"id":"c1","name":"Minuman","status_info":{"status":"APPROVED"},
               "products":[{"id":"p1","name":"Kopi","price":"1000","currency":"IDR"}]}
            ],"paging":{"after":"x"}}}
            """;
        List<CatalogCollection> collections = CatalogMex.parseCollections(json);
        assertThat(collections).hasSize(1);
        assertThat(collections.get(0).name()).isEqualTo("Minuman");
        assertThat(collections.get(0).products()).hasSize(1);

        CatalogProduct product = CatalogMex.parseProduct(
            "{\"xwa_product_catalog_get_product\":{\"product\":"
                + "{\"id\":\"p9\",\"name\":\"Susu\",\"price\":\"2000\",\"currency\":\"IDR\"}}}");
        assertThat(product.id()).isEqualTo("p9");
        assertThat(CatalogMex.parseCatalog("not json").products()).isEmpty();
        assertThat(CatalogMex.parseCollections("{}")).isEmpty();
    }

    @Test
    void editProfileDeltaStanza() {
        BinaryNode iq = BusinessStanzas.editBusinessProfileIq("iq1",
            BusinessStanzas.EditProfile.builder()
                .address("Jl. Merdeka 1")
                .description("Toko kopi")
                .websites(List.of("https://example.com"))
                .categoryIds(List.of("1234"))
                .businessHours("Asia/Jakarta", List.of(
                    new BusinessProfile.BusinessHourConfig("mon", "specific_hours", "540", "1020"),
                    new BusinessProfile.BusinessHourConfig("sat", "open_24h", "0", "0")))
                .build());
        assertThat(iq.tag()).isEqualTo("iq");
        assertThat(iq.attr("type")).isEqualTo("set");
        assertThat(iq.attr("xmlns")).isEqualTo("w:biz");
        BinaryNode profile = iq.child("business_profile");
        assertThat(profile.attr("v")).isEqualTo("3");
        assertThat(profile.attr("mutation_type")).isEqualTo("delta");
        assertThat(profile.child("address").textContent()).isEqualTo("Jl. Merdeka 1");
        assertThat(profile.child("email")).isNull();
        assertThat(profile.children("website")).hasSize(1);
        assertThat(profile.child("categories").child("category").attr("id")).isEqualTo("1234");
        BinaryNode hours = profile.child("business_hours");
        assertThat(hours.attr("timezone")).isEqualTo("Asia/Jakarta");
        List<BinaryNode> configs = hours.children("business_hours_config");
        assertThat(configs.get(0).attr("open_time")).isEqualTo("540");
        assertThat(configs.get(1).attr("open_time")).isNull();
    }

    @Test
    void editProfileValidation() {
        assertThatThrownBy(() -> BusinessStanzas.editBusinessProfileIq("x",
            BusinessStanzas.EditProfile.builder()
                .websites(List.of("a", "b", "c")).build()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BusinessStanzas.editBusinessProfileIq("x",
            BusinessStanzas.EditProfile.builder().build()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BusinessStanzas.editBusinessProfileIq("x",
            BusinessStanzas.EditProfile.builder()
                .businessHours("Asia/Jakarta", List.of(
                    new BusinessProfile.BusinessHourConfig("mon", "closed", null, null)))
                .build()))
            .isInstanceOf(IllegalArgumentException.class);
        BinaryNode cleared = BusinessStanzas.editBusinessProfileIq("x",
            BusinessStanzas.EditProfile.builder().websites(List.of()).build());
        assertThat(cleared.child("business_profile").child("website").textContent()).isNull();
    }

    @Test
    void quickReplyAndAssignmentActions() {
        AppStateActions.Pending qr = AppStateActions.quickReply(
            "qr1", "/halo", "Halo kak", List.of("halo", "hai"), 0);
        assertThat(qr.index()).containsExactly("quick_reply", "qr1");
        assertThat(qr.value().getQuickReplyAction().getShortcut()).isEqualTo("/halo");
        assertThat(qr.value().getQuickReplyAction().getKeywordsList())
            .containsExactly("halo", "hai");

        AppStateActions.Pending del = AppStateActions.deleteQuickReply("qr1");
        assertThat(del.operation().name()).isEqualTo("REMOVE");
        assertThat(del.value().getQuickReplyAction().getDeleted()).isTrue();

        AppStateActions.Pending assign =
            AppStateActions.chatAssignment("6281@s.whatsapp.net", "agent-1");
        assertThat(assign.index())
            .containsExactly("agentChatAssignment", "6281@s.whatsapp.net");
        assertThat(assign.value().getChatAssignment().getDeviceAgentID())
            .isEqualTo("agent-1");
        assertThat(AppStateActions.chatAssignment("6281@s.whatsapp.net", null)
            .operation().name()).isEqualTo("REMOVE");

        AppStateActions.Pending agent =
            AppStateActions.deviceAgent("agent-1", "CS Satu", 1, false);
        assertThat(agent.index()).containsExactly("deviceAgent", "agent-1");
        assertThat(agent.value().getAgentAction().getName()).isEqualTo("CS Satu");
    }

    @Test
    void greetingFiresFirstAndAfterSilenceOnly() {
        AutomatedMessages auto = new AutomatedMessages();
        auto.setGreeting(AutomatedMessages.Greeting.of("Halo, selamat datang"));
        long t0 = 1_700_000_000_000L;
        LocalDateTime now = LocalDateTime.of(2026, 12, 21, 9, 0);
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, t0, now, 60_000))
            .isEqualTo("Halo, selamat datang");
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, t0 + 60_000, now, 60_000))
            .isNull();
        long later = t0 + AutomatedMessages.GREETING_SILENCE_MS + 60_000;
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, later, now, 60_000))
            .isEqualTo("Halo, selamat datang");
    }

    @Test
    void awayOutsideBusinessHoursAndRecipients() {
        AutomatedMessages auto = new AutomatedMessages();
        auto.setAway(AutomatedMessages.Away.outsideBusinessHours("Kami tutup",
            Map.of(DayOfWeek.MONDAY,
                new AutomatedMessages.Window(LocalTime.of(9, 0), LocalTime.of(17, 0)))));
        long t0 = 1_700_000_000_000L;
        // 2026-12-21 is a Monday.
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, t0,
            LocalDateTime.of(2026, 12, 21, 10, 0), 60_000)).isNull();
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, t0 + 60_000,
            LocalDateTime.of(2026, 12, 21, 20, 0), 60_000)).isEqualTo("Kami tutup");
        // Cooldown suppresses an immediate repeat.
        assertThat(auto.onIncoming("6281@s.whatsapp.net", false, t0 + 90_000,
            LocalDateTime.of(2026, 12, 21, 20, 1), 60_000)).isNull();

        AutomatedMessages only = new AutomatedMessages();
        only.setGreeting(new AutomatedMessages.Greeting(true, "Hai",
            AutomatedMessages.Recipients.ONLY, Set.of("6282@s.whatsapp.net")));
        assertThat(only.onIncoming("6281@s.whatsapp.net", false, t0,
            LocalDateTime.of(2026, 12, 21, 10, 0), 60_000)).isNull();
        assertThat(only.onIncoming("6282@s.whatsapp.net", false, t0,
            LocalDateTime.of(2026, 12, 21, 10, 0), 60_000)).isEqualTo("Hai");
    }

    @Test
    void coverPhotoStanzasAndUploadReceiptParsing() throws Exception {
        var upload = MediaUploader.parseBizCoverUpload(
            "{\"fbid\":123456789,\"meta_hmac\":\"hmac-1\",\"ts\":1700000000}");
        assertThat(upload.id()).isEqualTo("123456789");
        assertThat(upload.token()).isEqualTo("hmac-1");
        assertThat(upload.timestamp()).isEqualTo("1700000000");

        BinaryNode iq = BusinessStanzas.coverPhotoIq("iq-cover", upload);
        BinaryNode cover = iq.child("business_profile").child("cover_photo");
        assertThat(iq.attr("xmlns")).isEqualTo("w:biz");
        assertThat(cover.attr("op")).isEqualTo("update");
        assertThat(cover.attr("id")).isEqualTo("123456789");
        assertThat(cover.attr("token")).isEqualTo("hmac-1");
        assertThat(cover.attr("ts")).isEqualTo("1700000000");

        BinaryNode remove = BusinessStanzas.removeCoverPhotoIq("iq-rm", "123456789");
        BinaryNode removed = remove.child("business_profile").child("cover_photo");
        assertThat(removed.attr("op")).isEqualTo("delete");
        assertThat(removed.attr("id")).isEqualTo("123456789");
        assertThat(removed.attr("token")).isNull();

        BinaryNode profile = new BinaryNode("profile", Map.of("jid", "6281@s.whatsapp.net"),
            List.of(new BinaryNode("cover_photo", Map.of("id", "cover-9"), null)));
        assertThat(BusinessStanzas.coverPhotoId(profile)).isEqualTo("cover-9");
        assertThatThrownBy(() -> MediaUploader.parseBizCoverUpload("{}"))
            .isInstanceOf(java.io.IOException.class);
    }

    @Test
    void agentDirectoryAppliesSyncedMutations() {
        BusinessAgents directory = new BusinessAgents();
        directory.applyAll(List.of(
            mutation(AppStateActions.deviceAgent("agent-1", "CS Satu", 1, false)),
            mutation(AppStateActions.deviceAgent("agent-2", "CS Dua", 2, true)),
            mutation(AppStateActions.chatAssignment(
                "6281@s.whatsapp.net", "agent-1")),
            mutation(AppStateActions.chatAssignmentOpened(
                "6281@s.whatsapp.net", "agent-1", true)),
            mutation(AppStateActions.chatAssignment(
                "6282@s.whatsapp.net", "agent-2"))));

        assertThat(directory.agents()).extracting(BusinessAgents.Agent::id)
            .containsExactly("agent-1", "agent-2");
        assertThat(directory.agent("agent-2").deleted()).isTrue();
        assertThat(directory.assignedAgent("6281@s.whatsapp.net").name())
            .isEqualTo("CS Satu");
        assertThat(directory.assignment("6281@s.whatsapp.net").opened()).isTrue();
        assertThat(directory.assignedChats("agent-1"))
            .containsExactly("6281@s.whatsapp.net");

        directory.apply(mutation(AppStateActions.chatAssignment(
            "6281@s.whatsapp.net", null)));
        assertThat(directory.assignment("6281@s.whatsapp.net")).isNull();
        assertThat(directory.assignedChats("agent-1")).isEmpty();
    }

    private static AppStateProcessor.Mutation mutation(
            AppStateActions.Pending pending) {
        return new AppStateProcessor.Mutation(pending.operation(),
            Wa.SyncActionData.newBuilder()
                .setIndex(ByteString.copyFrom(pending.indexBytes()))
                .setValue(pending.value())
                .build(), new byte[0], new byte[0]);
    }
}
