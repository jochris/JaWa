package id.jawa.client;

import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import id.jawa.feature.business.AutomatedMessages;
import id.jawa.feature.business.BusinessAgents;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.feature.business.CatalogWrite;
import id.jawa.feature.payment.PaymentMessages;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.proto.Wa;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Service managing WhatsApp Business catalogs, profile editing, quick
 * replies, greeting/away automation, and SMB chat assignment.
 */
public final class BusinessService {

    private final JaWaClient client;

    BusinessService(JaWaClient client) {
        this.client = client;
    }

    /** Browses one catalog page via MEX; null jid means the own catalog. */
    public CompletableFuture<Catalog> getCatalog(String jid, int limit, String cursor) {
        return client.businessOps.getCatalog(jid, limit, cursor);
    }

    public CompletableFuture<Catalog> getCatalog(String jid) {
        return client.businessOps.getCatalog(jid);
    }

    /** Lists catalog collections via MEX; null jid means the own catalog. */
    public CompletableFuture<List<CatalogCollection>> getCollections(String jid, int limit) {
        return client.getCollections(jid, limit);
    }

    /** Fetches one catalog product via MEX. */
    public CompletableFuture<CatalogProduct> getProduct(String jid, String productId) {
        return client.businessOps.getCatalogProduct(jid, productId);
    }

    /** Fetches one catalog collection with its products via MEX. */
    public CompletableFuture<CatalogCollection> getCollection(
            String jid, String collectionId, int limit, String cursor) {
        return client.getCatalogCollection(jid, collectionId, limit, cursor);
    }

    public CompletableFuture<CatalogProduct> createProduct(
            CatalogWrite.ProductInput input) {
        return client.businessOps.createProduct(input);
    }

    public CompletableFuture<CatalogProduct> updateProduct(
            String productId, CatalogWrite.ProductInput input) {
        return client.businessOps.updateProduct(productId, input);
    }

    public CompletableFuture<Integer> deleteProducts(List<String> productIds) {
        return client.businessOps.deleteProducts(productIds);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection(
            String name, List<String> productIds) {
        return client.businessOps.createCollection(name, productIds);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection(
            String collectionId, String name, List<String> add,
            List<String> remove) {
        return client.businessOps.updateCollection(collectionId, name, add, remove);
    }

    public CompletableFuture<Void> deleteCollections(List<String> collectionIds) {
        return client.businessOps.deleteCollections(collectionIds);
    }

    public CompletableFuture<Void> reorderCollections(
            List<CatalogWrite.CollectionMove> moves) {
        return client.businessOps.reorderCollections(moves);
    }

    public CompletableFuture<Void> setProductVisibility(
            String productId, boolean visible) {
        return client.businessOps.setProductVisibility(productId, visible);
    }

    public CompletableFuture<Boolean> setCartEnabled(boolean enabled) {
        return client.businessOps.setCartEnabled(enabled);
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, CatalogProduct product, String businessOwnerJid,
            String body, String footer) {
        return client.businessOps.sendProductMessage(
            chatJid, product, businessOwnerJid, body, footer);
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, String productId, String title, String description,
            String currency, long price1000, String businessOwnerJid,
            String body, String footer) {
        return client.businessOps.sendProductMessage(chatJid, productId, title, description,
            currency, price1000, businessOwnerJid, body, footer);
    }

    /** Fetches a business profile. */
    public CompletableFuture<BusinessProfile> getProfile(String jid) {
        return client.businessOps.getBusinessProfile(jid);
    }

    /** Edits the own business profile (delta; null fields untouched). */
    public CompletableFuture<BinaryNode> updateProfile(BusinessStanzas.EditProfile edit) {
        return client.updateBusinessProfile(edit);
    }


    public CompletableFuture<String> updateCoverPhoto(byte[] imageBytes) {
        return client.businessOps.updateBusinessCoverPhoto(imageBytes);
    }

    public CompletableFuture<BinaryNode> setCoverPhoto(
            BusinessStanzas.CoverPhotoUpload upload) {
        return client.businessOps.setBusinessCoverPhoto(upload);
    }

    public CompletableFuture<BinaryNode> removeCoverPhoto(String coverPhotoId) {
        return client.businessOps.removeBusinessCoverPhoto(coverPhotoId);
    }

    public CompletableFuture<BusinessAgents> syncAgents() {
        return client.businessOps.syncBusinessAgents();
    }

    public BusinessAgents agentsDirectory() {
        return client.businessAgents();
    }

    public List<BusinessAgents.Agent> agents() {
        return client.businessOps.getBusinessAgents();
    }

    public List<BusinessAgents.Assignment> assignments() {
        return client.profileOps.getChatAssignments();
    }

    public BusinessAgents.Agent assignedAgent(String chatJid) {
        return client.businessOps.getAssignedAgent(chatJid);
    }

    public List<String> assignedChats(String agentId) {
        return client.profileOps.getAssignedChats(agentId);
    }

    /** Creates/edits a quick reply template. */
    public CompletableFuture<BinaryNode> setQuickReply(String id, String shortcut,
                                                       String message, List<String> keywords) {
        return client.businessOps.setQuickReply(id, shortcut, message, keywords);
    }

    /** Deletes a quick reply template. */
    public CompletableFuture<BinaryNode> deleteQuickReply(String id) {
        return client.businessOps.deleteQuickReply(id);
    }

    /** Registers/updates an SMB device agent. */
    public CompletableFuture<BinaryNode> setDeviceAgent(String agentId, String name,
                                                        int deviceId, boolean deleted) {
        return client.businessOps.setDeviceAgent(agentId, name, deviceId, deleted);
    }

    /** Assigns a chat to an SMB agent; null/blank agent unassigns. */
    public CompletableFuture<BinaryNode> assignChat(String chatJid, String deviceAgentId) {
        return client.assignChat(chatJid, deviceAgentId);
    }

    /** Marks an assigned chat opened/closed for an agent. */
    public CompletableFuture<BinaryNode> setChatAssignmentOpened(String chatJid,
                                                                 String agentId, boolean opened) {
        return client.profileOps.setChatAssignmentOpened(chatJid, agentId, opened);
    }

    /** Sends a payment request; amount is in thousandths of the currency. */
    public CompletableFuture<String> requestPayment(
            String chatJid, String currencyCodeIso4217, long amount1000,
            String requestFrom, String note, long expiryTimestampSec) {
        return client.sendRequestPayment(chatJid, currencyCodeIso4217,
            amount1000, requestFrom, note, expiryTimestampSec);
    }

    /** Sends a payment message, optionally answering a payment request. */
    public CompletableFuture<String> sendPayment(
            String chatJid, String note, Wa.MessageKey requestMessageKey) {
        return client.businessOps.sendPayment(chatJid, note, requestMessageKey);
    }

    /** Declines a received payment request. */
    public CompletableFuture<String> declinePaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return client.businessOps.declinePaymentRequest(chatJid, requestKey);
    }

    /** Cancels a payment request this account sent earlier. */
    public CompletableFuture<String> cancelPaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return client.businessOps.cancelPaymentRequest(chatJid, requestKey);
    }

    /** Sends an invoice message with its opaque token. */
    public CompletableFuture<String> sendInvoice(
            String chatJid, String note, String token) {
        return client.businessOps.sendInvoice(chatJid, note, token);
    }

    /** Sends a catalog order summary card; total in thousandths. */
    public CompletableFuture<String> sendOrder(
            String chatJid, String orderId, int itemCount,
            Wa.Message.OrderMessage.OrderStatus status, String message,
            String orderTitle, String sellerJid, String token,
            long totalAmount1000, String totalCurrencyCode) {
        return client.businessOps.sendOrder(chatJid, orderId, itemCount, status, message,
            orderTitle, sellerJid, token, totalAmount1000, totalCurrencyCode);
    }

    /** Sends a review-and-pay checkout (order_details native flow). */
    public CompletableFuture<String> reviewAndPay(
            String chatJid, String body, String footer,
            PaymentMessages.Checkout checkout) {
        return client.sendReviewAndPay(chatJid, body, footer, checkout);
    }

    /** Sends a payment-info native flow carrying the order payload. */
    public CompletableFuture<String> paymentInfo(
            String chatJid, String body, String footer,
            PaymentMessages.Checkout checkout) {
        return client.businessOps.sendPaymentInfo(chatJid, body, footer, checkout);
    }

    /** Sends an order-status follow-up for an earlier checkout. */
    public CompletableFuture<String> orderStatus(
            String chatJid, String body, String footer, String referenceId,
            String status, String description) {
        return client.businessOps.sendOrderStatus(chatJid, body, footer, referenceId,
            status, description);
    }

    /** Local greeting/away automation state (not synced to the phone). */
    public AutomatedMessages automatedMessages() {
        return client.automatedMessages();
    }

    /** Configures the local greeting message rule. */
    public void setGreeting(AutomatedMessages.Greeting greeting) {
        client.automatedMessages().setGreeting(greeting);
    }

    /** Configures the local away message rule. */
    public void setAway(AutomatedMessages.Away away) {
        client.automatedMessages().setAway(away);
    }

    /**
     * Feeds an incoming DM into greeting/away automation and sends the
     * automated text when a rule fires; resolves to the sent text or null.
     */
    public CompletableFuture<String> handleAutomatedReply(String chatJid,
                                                          boolean inAddressBook) {
        return client.businessOps.handleAutomatedReply(chatJid, inAddressBook);
    }
}
