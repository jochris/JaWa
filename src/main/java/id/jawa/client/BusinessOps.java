package id.jawa.client;

import id.jawa.domain.model.BusinessMessageLinkTarget;
import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.OrderDetails;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.appstate.PatchName;
import id.jawa.feature.business.BusinessAgents;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.feature.business.CatalogMex;
import id.jawa.feature.business.CatalogWrite;
import id.jawa.feature.payment.PaymentMessages;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.connection.ProxyConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

final class BusinessOps {

    private final JaWaClient c;

    BusinessOps(JaWaClient c) {
        this.c = c;
    }

    /** Sends a payment message, optionally answering a payment request. */
    public CompletableFuture<String> sendPayment(
            String chatJid, String note, Wa.MessageKey requestMessageKey) {
        return c.messageOps.sendMessage(chatJid,
            PaymentMessages.sendPayment(note, requestMessageKey, null, null));
    }

    /** Declines a received payment request. */
    public CompletableFuture<String> declinePaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return c.messageOps.sendMessage(chatJid,
            PaymentMessages.declinePaymentRequest(requestKey));
    }

    /** Cancels a payment request this account sent earlier. */
    public CompletableFuture<String> cancelPaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return c.messageOps.sendMessage(chatJid,
            PaymentMessages.cancelPaymentRequest(requestKey));
    }

    /** Sends a payment-service invite. */
    public CompletableFuture<String> sendPaymentInvite(
            String chatJid,
            Wa.Message.PaymentInviteMessage.ServiceType serviceType,
            long expiryTimestampSec) {
        return c.messageOps.sendMessage(chatJid,
            PaymentMessages.paymentInvite(serviceType, expiryTimestampSec));
    }

    /** Sends an invoice message with its opaque token. */
    public CompletableFuture<String> sendInvoice(
            String chatJid, String note, String token) {
        return c.messageOps.sendMessage(chatJid, PaymentMessages.invoice(note, token));
    }

    /**
     * Sends a catalog order summary card. Totals are in thousandths of
     * the currency unit.
     */
    public CompletableFuture<String> sendOrder(
            String chatJid, String orderId, int itemCount,
            Wa.Message.OrderMessage.OrderStatus status, String message,
            String orderTitle, String sellerJid, String token,
            long totalAmount1000, String totalCurrencyCode) {
        return c.messageOps.sendMessage(chatJid, PaymentMessages.order(orderId, itemCount,
            status, message, orderTitle, sellerJid, token, totalAmount1000,
            totalCurrencyCode, null));
    }

    /** Sends a payment-info native flow carrying the order payload. */
    public CompletableFuture<String> sendPaymentInfo(
            String chatJid, String body, String footer,
            PaymentMessages.Checkout checkout) {
        return c.messageOps.sendMessage(chatJid,
            PaymentMessages.paymentInfo(body, footer, checkout));
    }

    /** Sends an order-status follow-up reusing the checkout reference id. */
    public CompletableFuture<String> sendOrderStatus(
            String chatJid, String body, String footer, String referenceId,
            String status, String description) {
        return c.messageOps.sendMessage(chatJid, PaymentMessages.orderStatus(
            body, footer, referenceId, status, description));
    }

    static <T> List<T> joinInOrder(List<CompletableFuture<T>> futures) {
        return futures.stream().map(CompletableFuture::join).toList();
    }

    public CompletableFuture<BinaryNode> editLabel(String labelId, String name, int color, boolean deleted) {
        return c.retryOps.writeAppState(AppStateActions.editLabel(labelId, name, color, deleted));
    }

    public CompletableFuture<BinaryNode> labelChat(String labelId, String chatJid, boolean labeled) {
        return c.retryOps.writeAppState(AppStateActions.labelChat(labelId, chatJid, labeled));
    }

    /** Creates/edits a business quick reply template via app-state. */
    public CompletableFuture<BinaryNode> setQuickReply(String id, String shortcut,
                                                       String message, List<String> keywords) {
        return c.retryOps.writeAppState(AppStateActions.quickReply(id, shortcut, message, keywords, 0));
    }

    /** Deletes a business quick reply template via app-state. */
    public CompletableFuture<BinaryNode> deleteQuickReply(String id) {
        return c.retryOps.writeAppState(AppStateActions.deleteQuickReply(id));
    }

    /** Registers/updates an SMB device agent via app-state. */
    public CompletableFuture<BinaryNode> setDeviceAgent(String agentId, String name,
                                                        int deviceId, boolean deleted) {
        return c.retryOps.writeAppState(AppStateActions.deviceAgent(agentId, name, deviceId, deleted));
    }

    /**
     * Feeds an incoming DM into local greeting/away automation and sends the
     * automated text when a rule fires. Returns the sent text, or null.
     * Greeting/away have no companion wire protocol; this is local only.
     */
    public CompletableFuture<String> handleAutomatedReply(String chatJid,
                                                          boolean inAddressBook) {
        long nowMs = System.currentTimeMillis();
        String text = c.automatedMessages.onIncoming(chatJid, inAddressBook, nowMs,
            java.time.LocalDateTime.now(), 60_000L);
        if (text == null) return CompletableFuture.completedFuture(null);
        return c.messageOps.sendText(chatJid, text).thenApply(id -> text);
    }

    public CompletableFuture<BusinessProfile> getBusinessProfile(String jid) {
        String iqId = c.connectionOps.newIqId();
        String targetJid = jid.contains("@") ? jid : jid + "@s.whatsapp.net";
        BinaryNode profileNode = new BinaryNode("profile", Map.of("jid", targetJid), null);
        BinaryNode bizNode = new BinaryNode("business_profile", Map.of("v", "244"), List.of(profileNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "w:biz", "id", iqId),
            List.of(bizNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode bp = resp.child("business_profile");
            if (bp == null) {
                return null;
            }
            BinaryNode prof = bp.child("profile");
            if (prof == null) {
                return null;
            }
            String address = prof.child("address") != null ? prof.child("address").textContent() : null;
            String email = prof.child("email") != null ? prof.child("email").textContent() : null;
            String description = prof.child("description") != null ? prof.child("description").textContent() : null;
            List<String> websites = new ArrayList<>();
            for (BinaryNode w : prof.children("website")) {
                if (w.textContent() != null && !w.textContent().isEmpty()) {
                    websites.add(w.textContent());
                }
            }
            List<BusinessProfile.Category> categories = new ArrayList<>();
            BinaryNode catNode = prof.child("categories");
            if (catNode != null) {
                for (BinaryNode c : catNode.children("category")) {
                    categories.add(new BusinessProfile.Category(c.attr("id"), c.textContent()));
                }
            }
            BinaryNode bhNode = prof.child("business_hours");
            String timezone = bhNode != null ? bhNode.attr("timezone") : null;
            List<BusinessProfile.BusinessHourConfig> hours = new ArrayList<>();
            if (bhNode != null) {
                for (BinaryNode h : bhNode.children("business_hours_config")) {
                    hours.add(new BusinessProfile.BusinessHourConfig(
                        h.attr("day_of_week"),
                        h.attr("mode"),
                        h.attr("open_time"),
                        h.attr("close_time")
                    ));
                }
            }
            Map<String, String> options = new HashMap<>();
            BinaryNode poNode = prof.child("profile_options");
            if (poNode != null) {
                for (BinaryNode opt : poNode.childrenList()) {
                    if (opt.textContent() != null) {
                        options.put(opt.tag(), opt.textContent());
                    }
                }
            }
            return new BusinessProfile(
                prof.attr("jid"),
                address,
                email,
                description,
                websites,
                categories,
                timezone,
                hours,
                options,
                BusinessStanzas.coverPhotoId(prof)
            );
        });
    }

    /** Catalog owner addressed by LID when a mapping is known, else as given. */
    String catalogOwnerJid(String jid) {
        String target = jid == null || jid.isBlank()
            ? (c.creds != null ? c.creds.meJid : null)
            : (jid.contains("@") ? jid : jid + "@s.whatsapp.net");
        if (target == null) return null;
        return c.identityOps.lidForPn(target).orElse(target);
    }

    /** Browses one page of a business catalog via MEX (own catalog when jid null). */
    public CompletableFuture<Catalog> getCatalog(String jid, int limit, String cursor) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return c.connectionOps.sendMexQuery(CatalogMex.QUERY_CATALOG,
            CatalogMex.catalogVars(owner, limit <= 0 ? 10 : limit, cursor))
            .thenApply(CatalogMex::parseCatalog);
    }

    public CompletableFuture<Catalog> getCatalog(String jid) {
        return getCatalog(jid, 10, null);
    }

    /** Lists a business catalog's collections via MEX (own catalog when jid null). */
    public CompletableFuture<List<CatalogCollection>> getCollections(String jid, int limit) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return c.connectionOps.sendMexQuery(CatalogMex.QUERY_COLLECTIONS,
            CatalogMex.collectionsVars(owner, limit <= 0 ? 51 : limit, null))
            .thenApply(CatalogMex::parseCollections);
    }

    /** Fetches one catalog product via MEX. */
    public CompletableFuture<CatalogProduct> getCatalogProduct(String jid, String productId) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return c.connectionOps.sendMexQuery(CatalogMex.QUERY_PRODUCT,
            CatalogMex.productVars(owner, productId))
            .thenApply(CatalogMex::parseProduct);
    }

    /** Fetches one catalog collection (with its products) via MEX. */
    public CompletableFuture<CatalogCollection> getCatalogCollection(
            String jid, String collectionId, int limit, String cursor) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return c.connectionOps.sendMexQuery(CatalogMex.QUERY_SINGLE_COLLECTION,
            CatalogMex.singleCollectionVars(owner, collectionId,
                limit <= 0 ? 51 : limit, cursor))
            .thenApply(CatalogMex::parseSingleCollection);
    }

    String ownCatalogJid() {
        if (c.creds != null && c.creds.meLid != null && !c.creds.meLid.isBlank()) {
            return c.creds.meLid;
        }
        return c.creds != null ? c.creds.meJid : null;
    }

    CompletableFuture<CatalogWrite.AccessToken> businessAccessToken() {
        CatalogWrite.AccessToken cached = c.businessAccessToken;
        if (cached != null) return CompletableFuture.completedFuture(cached);
        CompletableFuture<CatalogWrite.AccessToken> pending =
            c.businessAccessTokenPending;
        if (pending != null) return pending;
        CompletableFuture<CatalogWrite.AccessToken> created =
            acquireBusinessAccessToken(0).whenComplete((token, error) -> {
                if (token != null) c.businessAccessToken = token;
                c.businessAccessTokenPending = null;
            });
        c.businessAccessTokenPending = created;
        return created;
    }

    CompletableFuture<CatalogWrite.AccessToken> acquireBusinessAccessToken(
            int attempt) {
        CompletableFuture<String> nonceFuture = new CompletableFuture<>();
        c.businessNonceWaiter = nonceFuture;
        CompletableFuture<String> timedNonce = nonceFuture.orTimeout(
            30, TimeUnit.SECONDS);
        return c.connectionOps.sendIqAsync(CatalogWrite.silentNonceRequest(c.connectionOps.newIqId()))
            .thenCompose(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business nonce request rejected: " + resp);
                }
                BinaryNode result = resp.child("result");
                String status = result != null ? result.attr("status") : null;
                if ("RecoveryRequired".equals(status)) {
                    throw new IllegalStateException(
                        "business access token recovery is required on the primary device");
                }
                if (status != null && !"Success".equals(status)) {
                    throw new IllegalStateException(
                        "unexpected business nonce response status: " + status);
                }
                return timedNonce;
            })
            .thenCompose(nonce -> c.connectionOps.sendIqAsync(
                CatalogWrite.accessTokenRequest(c.connectionOps.newIqId(), nonce)))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business access token request rejected: " + resp);
                }
                CatalogWrite.AccessToken token =
                    CatalogWrite.parseAccessTokenResponse(resp);
                if (token == null) {
                    throw new IllegalStateException(
                        "business access token response missing access_token or business_person");
                }
                return token;
            })
            .whenComplete((token, error) -> {
                if (c.businessNonceWaiter == nonceFuture) {
                    c.businessNonceWaiter = null;
                }
            })
            .exceptionallyCompose(error -> {
                Throwable cause = error instanceof CompletionException
                    && error.getCause() != null ? error.getCause() : error;
                if (attempt == 0 && cause.getMessage() != null
                        && cause.getMessage().contains("432")) {
                    return acquireBusinessAccessToken(1);
                }
                return CompletableFuture.failedFuture(cause);
            });
    }

    CompletableFuture<String> executeCatalogMutation(
            String docId, String inputJson) {
        return executeCatalogMutation(docId, inputJson, 0);
    }

    CompletableFuture<String> executeCatalogMutation(
            String docId, String inputJson, int attempt) {
        return businessAccessToken().thenCompose(token -> {
            String input = inputJson.substring(0, inputJson.length() - 1)
                + ",\"actor_id\":" + NewsletterMex.jsonString(token.actorId())
                + "}";
            String body = "{\"access_token\":"
                + NewsletterMex.jsonString(token.token())
                + ",\"doc_id\":" + NewsletterMex.jsonString(docId)
                + ",\"variables\":{\"input\":" + input + "}"
                + ",\"locale\":\"en_US\"}";
            HttpClient http = ProxyConfig.httpClient(
                c.proxy, Duration.ofSeconds(15));
            HttpRequest.Builder request = HttpRequest.newBuilder(
                    URI.create(CatalogWrite.FACEBOOK_GRAPHQL_ENDPOINT))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .timeout(Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.ofString(body));
            Jid me = c.creds != null ? Jid.parse(c.creds.meJid) : null;
            if (me != null && me.device() > 0) {
                request.header("X-WA-Device-ID", String.valueOf(me.device()));
            }
            return http.sendAsync(request.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenCompose(resp -> {
                    Map<String, Object> envelope =
                        NewsletterMex.parseObject(resp.body());
                    Object data = envelope != null ? envelope.get("data") : null;
                    List<Object> errors = envelope != null
                        ? NewsletterMex.list(envelope.get("errors")) : List.of();
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300
                            || !errors.isEmpty() || data == null) {
                        boolean authError = resp.statusCode() == 401
                            || resp.statusCode() == 403
                            || errors.stream().anyMatch(entry -> {
                                Map<String, Object> err =
                                    NewsletterMex.map(entry);
                                long code = err != null
                                    ? NewsletterMex.num(err.get("code")) : 0L;
                                return code == 190 || code == 400;
                            });
                        if (authError && attempt == 0) {
                            if (c.businessAccessToken == token) {
                                c.businessAccessToken = null;
                            }
                            return executeCatalogMutation(docId, inputJson, 1);
                        }
                        throw new IllegalStateException(
                            "catalog GraphQL mutation failed: HTTP "
                                + resp.statusCode() + " " + resp.body());
                    }
                    return CompletableFuture.completedFuture(
                        catalogDataJson(data));
                });
        });
    }

    static String catalogDataJson(Object data) {
        if (data instanceof Map<?, ?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append(NewsletterMex.jsonString(String.valueOf(entry.getKey())))
                    .append(':').append(catalogDataJson(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (data instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                out.append(catalogDataJson(list.get(i)));
            }
            return out.append(']').toString();
        }
        if (data instanceof String text) return NewsletterMex.jsonString(text);
        if (data instanceof Number || data instanceof Boolean) {
            return String.valueOf(data);
        }
        return "null";
    }

    CompletableFuture<CatalogWrite.ProductInput> uploadProductImages(
            CatalogWrite.ProductInput input) {
        List<byte[]> images = input.imageBytes();
        if (images == null || images.isEmpty()) {
            return CompletableFuture.completedFuture(input);
        }
        return c.mediaOps.refreshMediaConn().thenCompose(conn -> {
            List<CompletableFuture<String>> uploads = new ArrayList<>();
            for (byte[] image : images) {
                uploads.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return MediaUploader.uploadProductCatalogImage(
                            conn, image).url();
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                }));
            }
            return CompletableFuture.allOf(
                    uploads.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> {
                    List<String> urls = new ArrayList<>();
                    if (input.imageUrls() != null) urls.addAll(input.imageUrls());
                    for (CompletableFuture<String> upload : uploads) {
                        urls.add(upload.join());
                    }
                    return input.withImageUrls(urls);
                });
        });
    }

    public CompletableFuture<CatalogProduct> createProduct(
            CatalogWrite.ProductInput input) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateProduct(input);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        CatalogWrite.ProductInput withHidden = input.hidden() != null ? input
            : new CatalogWrite.ProductInput(input.name(), input.description(),
                input.price1000(), input.currency(), input.retailerId(),
                input.url(), false, input.imageUrls(), input.imageBytes(),
                input.originCountryCode());
        return uploadProductImages(withHidden).thenCompose(prepared ->
            executeCatalogMutation(CatalogWrite.DOC_ADD_PRODUCT,
                CatalogWrite.addProductInput(bizJid, prepared))
                .thenApply(json -> {
                    CatalogProduct product = CatalogWrite.parseProductMutation(
                        json, "xfb_whatsapp_catalog_add_product");
                    if (product == null) {
                        throw new IllegalStateException(
                            "catalog add product response missing product: " + json);
                    }
                    return product;
                }));
    }

    public CompletableFuture<CatalogProduct> updateProduct(
            String productId, CatalogWrite.ProductInput input) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(List.of(productId));
            CatalogWrite.validateProduct(input);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return uploadProductImages(input).thenCompose(prepared ->
            executeCatalogMutation(CatalogWrite.DOC_EDIT_PRODUCT,
                CatalogWrite.editProductInput(bizJid, productId, prepared))
                .thenApply(json -> {
                    CatalogProduct product = CatalogWrite.parseProductMutation(
                        json, "xfb_whatsapp_catalog_edit_product");
                    if (product == null) {
                        throw new IllegalStateException(
                            "catalog edit product response missing product: " + json);
                    }
                    return product;
                }));
    }

    public CompletableFuture<Integer> deleteProducts(List<String> productIds) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(productIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_DELETE_PRODUCT,
            CatalogWrite.deleteProductInput(bizJid, productIds))
            .thenApply(json -> {
                int deleted = CatalogWrite.parseDeletedCount(json);
                if (deleted < 0) {
                    throw new IllegalStateException(
                        "catalog delete product response missing deleted_count: "
                            + json);
                }
                return deleted;
            });
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection(
            String name, List<String> productIds) {
        return createCollection(name, productIds, null);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection(
            String name, List<String> productIds, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        if (bizJid == null || name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "collection name is required"));
        }
        try {
            CatalogWrite.validateIds(productIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_CREATE_COLLECTION,
            CatalogWrite.createCollectionInput(
                bizJid, name, productIds, catalogSessionId))
            .thenApply(json -> requireCollectionResult(json,
                "xfb_whatsapp_catalog_create_collection"));
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection(
            String collectionId, String name, List<String> add,
            List<String> remove) {
        return updateCollection(collectionId, name, add, remove, null);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection(
            String collectionId, String name, List<String> add,
            List<String> remove, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        boolean empty = (name == null || name.isBlank())
            && (add == null || add.isEmpty())
            && (remove == null || remove.isEmpty());
        if (bizJid == null || collectionId == null || collectionId.isBlank()
                || empty) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "invalid collection update"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_UPDATE_COLLECTION,
            CatalogWrite.updateCollectionInput(bizJid, collectionId, name,
                add, remove, catalogSessionId))
            .thenApply(json -> requireCollectionResult(json,
                "xfb_whatsapp_catalog_update_collection"));
    }

    CatalogWrite.CollectionResult requireCollectionResult(
            String json, String root) {
        CatalogWrite.CollectionResult result =
            CatalogWrite.parseCollectionResult(json, root);
        if (result == null || result.id() == null) {
            throw new IllegalStateException(
                "catalog collection response missing collection: " + json);
        }
        return result;
    }

    public CompletableFuture<Void> deleteCollections(List<String> collectionIds) {
        return deleteCollections(collectionIds, null);
    }

    public CompletableFuture<Void> deleteCollections(
            List<String> collectionIds, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(collectionIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_DELETE_COLLECTIONS,
            CatalogWrite.deleteCollectionsInput(
                bizJid, collectionIds, catalogSessionId))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_delete_collections")) {
                    throw new IllegalStateException(
                        "catalog delete collections failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Void> reorderCollections(
            List<CatalogWrite.CollectionMove> moves) {
        String bizJid = ownCatalogJid();
        if (bizJid == null || moves == null || moves.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "collection moves are required"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_REORDER_COLLECTIONS,
            CatalogWrite.reorderCollectionsInput(bizJid, moves))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_update_collection_list")) {
                    throw new IllegalStateException(
                        "catalog reorder collections failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Void> setProductVisibility(
            String productId, boolean visible) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(List.of(productId));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_PRODUCT_VISIBILITY,
            CatalogWrite.productVisibilityInput(bizJid, productId, visible))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_product_visibility_update")) {
                    throw new IllegalStateException(
                        "catalog product visibility update failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Boolean> setCartEnabled(boolean enabled) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_CART_ENABLED,
            CatalogWrite.cartEnabledInput(bizJid, enabled))
            .thenApply(json -> {
                Boolean value = CatalogWrite.parseCartEnabled(json);
                if (value == null) {
                    throw new IllegalStateException(
                        "catalog cart setting response missing cart_enabled: "
                            + json);
                }
                return value;
            });
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, CatalogProduct product, String businessOwnerJid,
            String body, String footer) {
        try {
            return c.messageOps.sendMessage(chatJid, CatalogWrite.productMessage(
                product, businessOwnerJid, body, footer));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, String productId, String title, String description,
            String currency, long price1000, String businessOwnerJid,
            String body, String footer) {
        return c.messageOps.sendMessage(chatJid, CatalogWrite.productMessage(productId, title,
            description, currency, price1000, businessOwnerJid, body, footer));
    }

    public CompletableFuture<BusinessAgents> syncBusinessAgents() {
        return c.retryOps.requestAppStateSync(PatchName.REGULAR, 0L)
            .thenApply(ignored -> c.businessAgents);
    }

    public java.util.List<BusinessAgents.Agent> getBusinessAgents() {
        return c.businessAgents.agents();
    }

    public BusinessAgents.Agent getAssignedAgent(String chatJid) {
        return c.businessAgents.assignedAgent(chatJid);
    }

    public CompletableFuture<String> updateBusinessCoverPhoto(byte[] imageBytes) {
        return c.mediaOps.refreshMediaConn().thenCompose(conn ->
            CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaUploader.uploadBizCoverPhoto(conn, imageBytes);
                } catch (Exception e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            })).thenCompose(upload -> setBusinessCoverPhoto(upload)
                .thenApply(ignored -> upload.id()));
    }

    public CompletableFuture<BinaryNode> setBusinessCoverPhoto(
            BusinessStanzas.CoverPhotoUpload upload) {
        return c.connectionOps.sendIqAsync(BusinessStanzas.coverPhotoIq(c.connectionOps.newIqId(), upload))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business cover photo update rejected: " + resp);
                }
                return resp;
            });
    }

    public CompletableFuture<BinaryNode> removeBusinessCoverPhoto(String coverPhotoId) {
        return c.connectionOps.sendIqAsync(BusinessStanzas.removeCoverPhotoIq(c.connectionOps.newIqId(), coverPhotoId))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business cover photo removal rejected: " + resp);
                }
                return resp;
            });
    }

    public CompletableFuture<BusinessMessageLinkTarget> resolveBusinessMessageLink(String codeOrUrl) {
        String code = codeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        String iqId = c.connectionOps.newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of("code", code), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("type", "get", "xmlns", "w:qr", "id", iqId),
            List.of(qrNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode child = resp.child("qr");
            if (child == null) {
                return null;
            }
            String jid = child.attr("jid");
            String pushName = child.attr("notify");
            String message = child.child("message") != null ? child.child("message").textContent() : null;
            BinaryNode biz = child.child("business");
            boolean isSigned = false;
            String verifiedName = null;
            String verifiedLevel = null;
            if (biz != null) {
                isSigned = "true".equalsIgnoreCase(biz.attr("is_signed"));
                verifiedName = biz.attr("verified_name");
                verifiedLevel = biz.attr("verified_level");
            }
            return new BusinessMessageLinkTarget(
                jid,
                pushName,
                message,
                isSigned,
                verifiedName,
                verifiedLevel
            );
        });
    }

    public CompletableFuture<OrderDetails> getOrderDetails(String orderId, String tokenBase64) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode widthNode = new BinaryNode("width", Map.of(), "100".getBytes(StandardCharsets.UTF_8));
        BinaryNode heightNode = new BinaryNode("height", Map.of(), "100".getBytes(StandardCharsets.UTF_8));
        BinaryNode dimsNode = new BinaryNode("image_dimensions", Map.of(), List.of(widthNode, heightNode));
        BinaryNode tokenNode = new BinaryNode("token", Map.of(), tokenBase64.getBytes(StandardCharsets.UTF_8));
        BinaryNode orderNode = new BinaryNode("order",
            Map.of("op", "get", "id", orderId),
            List.of(dimsNode, tokenNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of(
                "to", Jid.SERVER_WHATSAPP,
                "type", "get",
                "xmlns", "fb:thrift_iq",
                "smax_id", "5",
                "id", iqId
            ),
            List.of(orderNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode ord = resp.child("order");
            if (ord == null) return null;
            String id = ord.attr("id");
            long createdAt = 0L;
            try {
                String ts = ord.attr("creation_ts");
                if (ts != null) createdAt = Long.parseLong(ts);
            } catch (Exception ignored) {}

            String catalogId = null;
            BinaryNode catNode = ord.child("catalog");
            if (catNode != null) {
                BinaryNode catIdNode = catNode.child("id");
                if (catIdNode != null) catalogId = catIdNode.textContent();
            }

            OrderDetails.OrderPrice price = null;
            BinaryNode priceNode = ord.child("price");
            if (priceNode != null) {
                long subtotal = 0L;
                long total = 0L;
                try {
                    BinaryNode sub = priceNode.child("subtotal");
                    if (sub != null && sub.textContent() != null) subtotal = Long.parseLong(sub.textContent());
                } catch (Exception ignored) {}
                try {
                    BinaryNode tot = priceNode.child("total");
                    if (tot != null && tot.textContent() != null) total = Long.parseLong(tot.textContent());
                } catch (Exception ignored) {}
                String currency = priceNode.child("currency") != null ? priceNode.child("currency").textContent() : null;
                String status = priceNode.child("price_status") != null ? priceNode.child("price_status").textContent() : null;
                price = new OrderDetails.OrderPrice(subtotal, total, currency, status);
            }

            List<OrderDetails.OrderProduct> products = new ArrayList<>();
            for (BinaryNode pNode : ord.children("product")) {
                String pId = pNode.child("id") != null ? pNode.child("id").textContent() : null;
                String pName = pNode.child("name") != null ? pNode.child("name").textContent() : null;
                long pPrice = 0L;
                try {
                    BinaryNode pr = pNode.child("price");
                    if (pr != null && pr.textContent() != null) pPrice = Long.parseLong(pr.textContent());
                } catch (Exception ignored) {}
                String pCurrency = pNode.child("currency") != null ? pNode.child("currency").textContent() : null;
                int pQuantity = 1;
                try {
                    BinaryNode qty = pNode.child("quantity");
                    if (qty != null && qty.textContent() != null) pQuantity = Integer.parseInt(qty.textContent());
                } catch (Exception ignored) {}
                String imgId = null;
                String imgUrl = null;
                BinaryNode imgNode = pNode.child("image");
                if (imgNode != null) {
                    if (imgNode.child("id") != null) imgId = imgNode.child("id").textContent();
                    if (imgNode.child("url") != null) imgUrl = imgNode.child("url").textContent();
                }
                products.add(new OrderDetails.OrderProduct(
                    pId, pName, pPrice, pCurrency, pQuantity, imgId, imgUrl
                ));
            }

            return new OrderDetails(id, createdAt, catalogId, price, products);
        });
    }
}
