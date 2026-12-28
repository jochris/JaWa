package id.jawa.feature.business;

import id.jawa.domain.model.CatalogProduct;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class CatalogWrite {

    public static final String DOC_ADD_PRODUCT = "24249359867999500";
    public static final String DOC_EDIT_PRODUCT = "9889773371084956";
    public static final String DOC_DELETE_PRODUCT = "9376108569185474";
    public static final String DOC_CREATE_COLLECTION = "29361942130088470";
    public static final String DOC_UPDATE_COLLECTION = "24486970300891371";
    public static final String DOC_DELETE_COLLECTIONS = "29970196299234260";
    public static final String DOC_REORDER_COLLECTIONS = "9930298893688430";
    public static final String DOC_PRODUCT_VISIBILITY = "9665162096898581";
    public static final String DOC_CART_ENABLED = "9797519763673469";
    public static final String FACEBOOK_GRAPHQL_ENDPOINT =
        "https://graph.facebook.com/graphql";

    private CatalogWrite() {}

    public record ProductInput(String name, String description, long price1000,
                               String currency, String retailerId, String url,
                               Boolean hidden, List<String> imageUrls,
                               List<byte[]> imageBytes,
                               String originCountryCode) {
        public ProductInput(String name, String description, long price1000,
                            String currency, List<String> imageUrls) {
            this(name, description, price1000, currency, null, null, false,
                imageUrls, List.of(), null);
        }

        public ProductInput withImageUrls(List<String> urls) {
            return new ProductInput(name, description, price1000, currency,
                retailerId, url, hidden, urls, List.of(), originCountryCode);
        }
    }

    public record CollectionResult(String id, String reviewStatus) {}

    public record CollectionMove(String id, int fromIndex, int toIndex) {}

    public record AccessToken(String token, String actorId) {}

    public static BinaryNode silentNonceRequest(String iqId) {
        return new BinaryNode("iq", Map.of(
            "to", "s.whatsapp.net", "type", "get",
            "xmlns", "fb:thrift_iq", "smax_id", "118", "id", iqId), null);
    }

    public static BinaryNode accessTokenRequest(String iqId, String nonce) {
        return new BinaryNode("iq", Map.of(
            "to", "s.whatsapp.net", "type", "get",
            "xmlns", "fb:thrift_iq", "smax_id", "104", "id", iqId),
            List.of(new BinaryNode("parameters", Map.of(),
                List.of(BinaryNode.text("code", Map.of(), nonce)))));
    }

    public static String nonceFromNotification(BinaryNode node) {
        if (node == null || !"notification".equals(node.tag())) return null;
        BinaryNode child = node.child("wa_ad_account_nonce");
        if (child == null) return null;
        try {
            String text = child.textContent();
            return text == null || text.isBlank() ? null : text.trim();
        } catch (IllegalStateException e) {
            return null;
        }
    }

    public static AccessToken parseAccessTokenResponse(BinaryNode node) {
        if (node == null) return null;
        BinaryNode tokenNode = node.child("access_token");
        BinaryNode person = node.child("business_person");
        String token = null;
        if (tokenNode != null) {
            try {
                token = tokenNode.textContent();
            } catch (IllegalStateException ignored) {
            }
        }
        String actorId = person != null ? person.attr("id") : null;
        if (token == null || token.isBlank()
                || actorId == null || actorId.isBlank()) {
            return null;
        }
        return new AccessToken(token.trim(), actorId);
    }

    public static String productInfoJson(ProductInput input) {
        validateProduct(input);
        StringBuilder out = new StringBuilder("{");
        out.append("\"name\":").append(NewsletterMex.jsonString(input.name()));
        out.append(",\"media\":{\"image\":[");
        List<String> urls = input.imageUrls() == null ? List.of() : input.imageUrls();
        for (int i = 0; i < urls.size(); i++) {
            if (i > 0) out.append(',');
            out.append("{\"url\":").append(NewsletterMex.jsonString(urls.get(i)))
                .append('}');
        }
        out.append("]}");
        if (input.hidden() != null) {
            out.append(",\"is_hidden\":").append(input.hidden());
        }
        appendString(out, "description", input.description());
        appendString(out, "url", input.url());
        appendString(out, "retailer_id", input.retailerId());
        if (input.price1000() >= 0 && input.currency() != null
                && !input.currency().isBlank()) {
            out.append(",\"currency\":")
                .append(NewsletterMex.jsonString(input.currency()));
            out.append(",\"price\":")
                .append(NewsletterMex.jsonString(String.valueOf(input.price1000())));
        }
        if (input.originCountryCode() == null
                || input.originCountryCode().isBlank()) {
            out.append(",\"compliance_category\":\"COUNTRY_ORIGIN_EXEMPT\"");
        } else {
            out.append(",\"compliance_info\":{\"country_code_origin\":")
                .append(NewsletterMex.jsonString(input.originCountryCode()))
                .append('}');
        }
        return out.append('}').toString();
    }

    public static String addProductInput(String bizJid, ProductInput input) {
        return "{\"product\":{\"biz_jid\":"
            + NewsletterMex.jsonString(bizJid)
            + ",\"width\":100,\"height\":100,\"product_info\":"
            + productInfoJson(input) + "}}";
    }

    public static String editProductInput(String bizJid, String productId,
                                          ProductInput input) {
        return "{\"product\":{\"biz_jid\":"
            + NewsletterMex.jsonString(bizJid)
            + ",\"product_id\":" + NewsletterMex.jsonString(productId)
            + ",\"width\":100,\"height\":100,\"product_info\":"
            + productInfoJson(input) + "}}";
    }

    public static String deleteProductInput(String bizJid, List<String> productIds) {
        return "{\"biz_jid\":" + NewsletterMex.jsonString(bizJid)
            + ",\"product_ids\":" + stringArray(productIds) + "}";
    }

    public static String createCollectionInput(String bizJid, String name,
                                               List<String> productIds,
                                               String catalogSessionId) {
        return "{\"collection\":{\"name\":" + NewsletterMex.jsonString(name)
            + ",\"product_ids\":" + stringArray(productIds)
            + ",\"biz_jid\":" + NewsletterMex.jsonString(bizJid)
            + sessionField(catalogSessionId) + "}}";
    }

    public static String updateCollectionInput(String bizJid, String collectionId,
                                               String name, List<String> add,
                                               List<String> remove,
                                               String catalogSessionId) {
        StringBuilder out = new StringBuilder("{\"collection\":{\"id\":");
        out.append(NewsletterMex.jsonString(collectionId));
        if (name != null) {
            out.append(",\"name\":").append(NewsletterMex.jsonString(name));
        }
        if (add != null && !add.isEmpty()) {
            out.append(",\"add\":{\"ids\":").append(stringArray(add)).append('}');
        }
        if (remove != null && !remove.isEmpty()) {
            out.append(",\"remove\":{\"ids\":").append(stringArray(remove))
                .append('}');
        }
        out.append(",\"biz_jid\":").append(NewsletterMex.jsonString(bizJid));
        out.append(sessionField(catalogSessionId));
        return out.append("}}").toString();
    }

    public static String deleteCollectionsInput(String bizJid, List<String> ids,
                                                String catalogSessionId) {
        return "{\"collections\":{\"collection_ids\":" + stringArray(ids)
            + ",\"biz_jid\":" + NewsletterMex.jsonString(bizJid)
            + sessionField(catalogSessionId) + "}}";
    }

    public static String reorderCollectionsInput(String bizJid,
                                                 List<CollectionMove> moves) {
        StringBuilder out = new StringBuilder("{\"biz_jid\":");
        out.append(NewsletterMex.jsonString(bizJid)).append(",\"move\":[");
        for (int i = 0; i < moves.size(); i++) {
            CollectionMove move = moves.get(i);
            if (i > 0) out.append(',');
            out.append("{\"collection_id\":")
                .append(NewsletterMex.jsonString(move.id()))
                .append(",\"from_index\":").append(move.fromIndex())
                .append(",\"to_index\":").append(move.toIndex()).append('}');
        }
        return out.append("]}").toString();
    }

    public static String productVisibilityInput(String bizJid, String productId,
                                                boolean visible) {
        return "{\"jid\":" + NewsletterMex.jsonString(bizJid)
            + ",\"products\":[{\"product_id\":"
            + NewsletterMex.jsonString(productId)
            + ",\"is_hidden\":" + (!visible) + "}]}";
    }

    public static String cartEnabledInput(String bizJid, boolean enabled) {
        return "{\"biz_jid\":" + NewsletterMex.jsonString(bizJid)
            + ",\"cart_enabled\":" + enabled + "}";
    }

    public static CatalogProduct parseProductMutation(String dataJson, String root) {
        Map<String, Object> data = NewsletterMex.parseObject(dataJson);
        Map<String, Object> wrap = data != null
            ? NewsletterMex.map(data.get(root)) : null;
        Map<String, Object> product = wrap != null
            ? NewsletterMex.map(wrap.get("product")) : null;
        return CatalogMex.parseProductNode(product);
    }

    public static int parseDeletedCount(String dataJson) {
        Map<String, Object> data = NewsletterMex.parseObject(dataJson);
        Map<String, Object> wrap = data != null
            ? NewsletterMex.map(data.get("xfb_whatsapp_catalog_delete_product"))
            : null;
        if (wrap == null || wrap.get("deleted_count") == null) return -1;
        return (int) NewsletterMex.num(wrap.get("deleted_count"));
    }

    public static CollectionResult parseCollectionResult(String dataJson,
                                                         String root) {
        Map<String, Object> data = NewsletterMex.parseObject(dataJson);
        Map<String, Object> wrap = data != null
            ? NewsletterMex.map(data.get(root)) : null;
        Map<String, Object> collection = wrap != null
            ? NewsletterMex.map(wrap.get("collection")) : null;
        if (collection == null) return null;
        Map<String, Object> status = NewsletterMex.map(collection.get("status_info"));
        return new CollectionResult(NewsletterMex.str(collection.get("id")),
            status != null ? NewsletterMex.str(status.get("status")) : null);
    }

    public static boolean parseSuccess(String dataJson, String root) {
        Map<String, Object> data = NewsletterMex.parseObject(dataJson);
        Map<String, Object> wrap = data != null
            ? NewsletterMex.map(data.get(root)) : null;
        return wrap != null && Boolean.TRUE.equals(wrap.get("success"));
    }

    public static Boolean parseCartEnabled(String dataJson) {
        Map<String, Object> data = NewsletterMex.parseObject(dataJson);
        Map<String, Object> wrap = data != null
            ? NewsletterMex.map(data.get("xfb_whatsapp_smb_commerce_settings"))
            : null;
        Object value = wrap != null ? wrap.get("cart_enabled") : null;
        return value instanceof Boolean b ? b : null;
    }

    public static Wa.Message productMessage(CatalogProduct product,
                                            String businessOwnerJid,
                                            String body, String footer) {
        if (product == null || product.id() == null) {
            throw new IllegalArgumentException("product with id is required");
        }
        Wa.Message.ProductMessage.ProductSnapshot.Builder snapshot =
            Wa.Message.ProductMessage.ProductSnapshot.newBuilder()
                .setProductId(product.id());
        if (product.name() != null) snapshot.setTitle(product.name());
        if (product.description() != null) {
            snapshot.setDescription(product.description());
        }
        if (product.currency() != null) snapshot.setCurrencyCode(product.currency());
        snapshot.setPriceAmount1000(product.price());
        if (product.retailerId() != null) {
            snapshot.setRetailerId(product.retailerId());
        }
        if (product.url() != null) snapshot.setUrl(product.url());
        if (product.imageUrls() != null && !product.imageUrls().isEmpty()) {
            snapshot.setProductImageCount(product.imageUrls().size());
            snapshot.setProductImage(Wa.Message.ImageMessage.newBuilder()
                .setUrl(product.imageUrls().get(0)));
        }
        Wa.Message.ProductMessage.Builder builder =
            Wa.Message.ProductMessage.newBuilder().setProduct(snapshot.build());
        if (businessOwnerJid != null) builder.setBusinessOwnerJid(businessOwnerJid);
        if (body != null) builder.setBody(body);
        if (footer != null) builder.setFooter(footer);
        return Wa.Message.newBuilder().setProductMessage(builder.build()).build();
    }

    public static Wa.Message productMessage(String productId, String title,
                                            String description, String currency,
                                            long price1000, String businessOwnerJid,
                                            String body, String footer) {
        return productMessage(new CatalogProduct(productId, title, description,
            price1000, currency, null, null, false, List.of(), null, null),
            businessOwnerJid, body, footer);
    }

    public static void validateProduct(ProductInput input) {
        if (input == null || input.name() == null || input.name().isBlank()) {
            throw new IllegalArgumentException("product name is required");
        }
        if (input.price1000() < 0) {
            throw new IllegalArgumentException("product price cannot be negative");
        }
    }

    public static void validateIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("at least one id is required");
        }
        List<String> seen = new ArrayList<>();
        for (String id : ids) {
            if (id == null || id.isBlank() || seen.contains(id)) {
                throw new IllegalArgumentException(
                    "ids must be distinct and non-empty");
            }
            seen.add(id);
        }
    }

    private static String sessionField(String catalogSessionId) {
        return catalogSessionId == null || catalogSessionId.isBlank() ? ""
            : ",\"catalog_session_id\":"
                + NewsletterMex.jsonString(catalogSessionId);
    }

    private static String stringArray(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        if (values != null) {
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) out.append(',');
                out.append(NewsletterMex.jsonString(values.get(i)));
            }
        }
        return out.append(']').toString();
    }

    private static void appendString(StringBuilder out, String key, String value) {
        if (value != null && !value.isBlank()) {
            out.append(",\"").append(key).append("\":")
                .append(NewsletterMex.jsonString(value));
        }
    }
}
