package id.jawa.feature.business;

import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import id.jawa.feature.newsletter.NewsletterMex;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MEX operations for browsing WhatsApp Business catalogs.
 * <p>
 * Catalog reads moved from the legacy {@code w:biz:catalog} IQ (which the
 * server stopped answering) to the MEX queries WhatsApp Web uses; the
 * catalog owner is addressed by LID when known. Doc IDs rotate with WA Web
 * bundles, so they are constants to refresh, not stable API. Catalog writes
 * live in {@link CatalogWrite} and go to Facebook GraphQL like WA Web.
 * Prices stay in the wire form: thousandths of the currency unit.
 */
public final class CatalogMex {

    public static final String QUERY_CATALOG = "29516483177936279";
    public static final String QUERY_COLLECTIONS = "29398139243143451";
    public static final String QUERY_PRODUCT = "28846496438335971";
    public static final String QUERY_SINGLE_COLLECTION = "40688642257401415";

    private CatalogMex() {}

    // ---- variable builders (numerics stringified, as WA Web sends them) ----

    public static String catalogVars(String ownerJid, int limit, String cursor) {
        StringBuilder inner = new StringBuilder("{\"jid\":")
            .append(NewsletterMex.jsonString(ownerJid))
            .append(",\"limit\":").append(NewsletterMex.jsonString(String.valueOf(Math.max(1, limit))))
            .append(",\"width\":\"100\",\"height\":\"100\"");
        if (cursor != null && !cursor.isBlank()) {
            inner.append(",\"after\":").append(NewsletterMex.jsonString(cursor));
        }
        inner.append(",\"allow_shop_source\":\"ALLOWSHOPSOURCE_TRUE\"}");
        return "{\"request\":{\"product_catalog\":" + inner + "}}";
    }

    public static String collectionsVars(String ownerJid, int limit, String cursor) {
        String lim = NewsletterMex.jsonString(String.valueOf(Math.max(1, limit)));
        StringBuilder inner = new StringBuilder("{\"biz_jid\":")
            .append(NewsletterMex.jsonString(ownerJid))
            .append(",\"collection_limit\":").append(lim)
            .append(",\"item_limit\":").append(lim)
            .append(",\"width\":\"100\",\"height\":\"100\"");
        if (cursor != null && !cursor.isBlank()) {
            inner.append(",\"after\":").append(NewsletterMex.jsonString(cursor));
        }
        return "{\"request\":{\"collections\":" + inner.append('}') + "}}";
    }

    public static String productVars(String ownerJid, String productId) {
        return "{\"request\":{\"product\":{\"jid\":"
            + NewsletterMex.jsonString(ownerJid)
            + ",\"product_id\":" + NewsletterMex.jsonString(productId)
            + ",\"width\":\"100\",\"height\":\"100\",\"fetch_compliance_info\":false}}}";
    }

    public static String singleCollectionVars(String ownerJid, String collectionId,
                                              int limit, String cursor) {
        StringBuilder inner = new StringBuilder("{\"biz_jid\":")
            .append(NewsletterMex.jsonString(ownerJid))
            .append(",\"id\":").append(NewsletterMex.jsonString(collectionId))
            .append(",\"limit\":")
            .append(NewsletterMex.jsonString(String.valueOf(Math.max(1, limit))))
            .append(",\"width\":\"100\",\"height\":\"100\"");
        if (cursor != null && !cursor.isBlank()) {
            inner.append(",\"after\":").append(NewsletterMex.jsonString(cursor));
        }
        return "{\"request\":{\"collection\":" + inner.append('}') + "}}";
    }

    // ---- response parsers ----

    public static Catalog parseCatalog(String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> wrap = root != null
            ? NewsletterMex.map(root.get("xwa_product_catalog_get_product_catalog")) : null;
        Map<String, Object> catalog = wrap != null
            ? NewsletterMex.map(wrap.get("product_catalog")) : null;
        if (catalog == null) catalog = wrap;
        if (catalog == null) return new Catalog(List.of(), null);
        return new Catalog(parseProducts(catalog.get("products")), pagingAfter(catalog));
    }

    public static List<CatalogCollection> parseCollections(String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> wrap = root != null
            ? NewsletterMex.map(root.get("xwa_product_catalog_get_collections")) : null;
        List<CatalogCollection> out = new ArrayList<>();
        if (wrap == null) return out;
        for (Object entry : NewsletterMex.list(wrap.get("collections"))) {
            CatalogCollection collection = parseCollection(NewsletterMex.map(entry));
            if (collection != null) out.add(collection);
        }
        return out;
    }

    public static CatalogCollection parseSingleCollection(String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> wrap = root != null
            ? NewsletterMex.map(root.get("xwa_product_catalog_get_single_collection")) : null;
        Map<String, Object> collection = wrap != null
            ? NewsletterMex.map(wrap.get("collection")) : null;
        return parseCollection(collection != null ? collection : wrap);
    }

    public static CatalogProduct parseProduct(String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> wrap = root != null
            ? NewsletterMex.map(root.get("xwa_product_catalog_get_product")) : null;
        Map<String, Object> product = wrap != null
            ? NewsletterMex.map(wrap.get("product")) : null;
        return parseProductNode(product != null ? product : wrap);
    }

    static CatalogCollection parseCollection(Map<String, Object> node) {
        if (node == null || NewsletterMex.str(node.get("id")) == null) return null;
        Map<String, Object> statusInfo = NewsletterMex.map(node.get("status_info"));
        return new CatalogCollection(
            NewsletterMex.str(node.get("id")),
            NewsletterMex.str(node.get("name")),
            statusInfo != null ? NewsletterMex.str(statusInfo.get("status")) : null,
            parseProducts(node.get("products")));
    }

    static List<CatalogProduct> parseProducts(Object value) {
        List<CatalogProduct> out = new ArrayList<>();
        for (Object entry : NewsletterMex.list(value)) {
            CatalogProduct product = parseProductNode(NewsletterMex.map(entry));
            if (product != null) out.add(product);
        }
        return out;
    }

    static CatalogProduct parseProductNode(Map<String, Object> node) {
        if (node == null || NewsletterMex.str(node.get("id")) == null) return null;
        List<String> images = new ArrayList<>();
        Map<String, Object> media = NewsletterMex.map(node.get("media"));
        if (media != null) {
            for (Object img : NewsletterMex.list(media.get("images"))) {
                Map<String, Object> image = NewsletterMex.map(img);
                if (image == null) continue;
                String url = NewsletterMex.str(image.get("request_image_url"));
                if (url == null) url = NewsletterMex.str(image.get("original_image_url"));
                if (url != null) images.add(url);
            }
        }
        Map<String, Object> statusInfo = NewsletterMex.map(node.get("status_info"));
        String hidden = NewsletterMex.str(node.get("is_hidden"));
        return new CatalogProduct(
            NewsletterMex.str(node.get("id")),
            NewsletterMex.str(node.get("name")),
            NewsletterMex.str(node.get("description")),
            NewsletterMex.num(node.get("price")),
            NewsletterMex.str(node.get("currency")),
            NewsletterMex.str(node.get("retailer_id")),
            NewsletterMex.str(node.get("url")),
            hidden != null && hidden.toUpperCase().endsWith("_TRUE"),
            images,
            statusInfo != null ? NewsletterMex.str(statusInfo.get("status")) : null,
            NewsletterMex.str(node.get("product_availability")));
    }

    private static String pagingAfter(Map<String, Object> node) {
        Map<String, Object> paging = NewsletterMex.map(node.get("paging"));
        return paging != null ? NewsletterMex.str(paging.get("after")) : null;
    }
}
