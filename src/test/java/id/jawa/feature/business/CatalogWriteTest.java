package id.jawa.feature.business;

import id.jawa.domain.model.CatalogProduct;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CatalogWriteTest {

    @Test
    void buildsProductInputs() {
        CatalogWrite.ProductInput input = new CatalogWrite.ProductInput(
            "Roti", "800 g", 6500L, "EUR", "SKU-1",
            "https://example.com/roti", false,
            List.of("https://mmg.whatsapp.net/product/image/abc"),
            List.of(), "PT");
        String add = CatalogWrite.addProductInput("999@lid", input);
        assertThat(add).contains("\"biz_jid\":\"999@lid\"");
        assertThat(add).contains("\"name\":\"Roti\"");
        assertThat(add).contains("\"price\":\"6500\"");
        assertThat(add).contains("\"country_code_origin\":\"PT\"");
        assertThat(add).contains("\"is_hidden\":false");
        String edit = CatalogWrite.editProductInput("999@lid", "P1", input);
        assertThat(edit).contains("\"product_id\":\"P1\"");
        String exempt = CatalogWrite.productInfoJson(
            new CatalogWrite.ProductInput("X", null, 1000L, "IDR", List.of()));
        assertThat(exempt).contains("COUNTRY_ORIGIN_EXEMPT");
    }

    @Test
    void buildsCollectionAndVisibilityInputs() {
        assertThat(CatalogWrite.createCollectionInput(
            "999@lid", "Fresh", List.of("P1", "P2"), null))
            .contains("\"product_ids\":[\"P1\",\"P2\"]");
        assertThat(CatalogWrite.updateCollectionInput(
            "999@lid", "C1", null, List.of("P3"), List.of("P1"), "sess"))
            .contains("\"add\":{\"ids\":[\"P3\"]}")
            .contains("\"catalog_session_id\":\"sess\"");
        assertThat(CatalogWrite.productVisibilityInput("999@lid", "P1", false))
            .contains("\"is_hidden\":true");
        assertThat(CatalogWrite.deleteProductInput("999@lid", List.of("P1")))
            .contains("\"product_ids\":[\"P1\"]");
    }

    @Test
    void parsesMutationResponses() {
        String json = "{\"xfb_whatsapp_catalog_add_product\":{\"product\":"
            + "{\"id\":\"P9\",\"name\":\"Roti\",\"price\":\"6500\","
            + "\"currency\":\"EUR\",\"is_hidden\":false,"
            + "\"status_info\":{\"status\":\"APPROVED\"},"
            + "\"media\":{\"images\":[{\"request_image_url\":\"https://x/y\"}]}}}}";
        CatalogProduct product = CatalogWrite.parseProductMutation(
            json, "xfb_whatsapp_catalog_add_product");
        assertThat(product.id()).isEqualTo("P9");
        assertThat(product.price()).isEqualTo(6500L);
        assertThat(product.reviewStatus()).isEqualTo("APPROVED");
        assertThat(CatalogWrite.parseDeletedCount(
            "{\"xfb_whatsapp_catalog_delete_product\":{\"deleted_count\":2}}"))
            .isEqualTo(2);
        assertThat(CatalogWrite.parseSuccess(
            "{\"xfb_whatsapp_catalog_delete_collections\":{\"success\":true}}",
            "xfb_whatsapp_catalog_delete_collections")).isTrue();
    }

    @Test
    void parsesNonceAndTokenNodes() {
        BinaryNode notification = BinaryNode.children("notification",
            Map.of("type", "business"),
            List.of(BinaryNode.text("wa_ad_account_nonce", Map.of(), "nonce-1")));
        assertThat(CatalogWrite.nonceFromNotification(notification))
            .isEqualTo("nonce-1");
        BinaryNode response = BinaryNode.children("iq", Map.of("type", "result"),
            List.of(BinaryNode.text("access_token", Map.of(), "tok"),
                BinaryNode.of("business_person", Map.of("id", "42"))));
        CatalogWrite.AccessToken token =
            CatalogWrite.parseAccessTokenResponse(response);
        assertThat(token.actorId()).isEqualTo("42");
        assertThat(CatalogWrite.silentNonceRequest("1").attr("smax_id"))
            .isEqualTo("118");
        assertThat(CatalogWrite.accessTokenRequest("2", "nonce-1")
            .attr("smax_id")).isEqualTo("104");
    }

    @Test
    void buildsProductMessage() {
        Wa.Message message = CatalogWrite.productMessage(
            "P9", "Roti", "800 g", "EUR", 6500L,
            "6281@s.whatsapp.net", "Lihat produk", "Footer");
        assertThat(message.getProductMessage().getProduct().getProductId())
            .isEqualTo("P9");
        assertThat(message.getProductMessage().getProduct().getPriceAmount1000())
            .isEqualTo(6500L);
        assertThat(message.getProductMessage().getBusinessOwnerJid())
            .isEqualTo("6281@s.whatsapp.net");
        assertThat(message.getProductMessage().getBody()).isEqualTo("Lihat produk");
    }
}
