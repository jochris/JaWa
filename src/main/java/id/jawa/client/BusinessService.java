package id.jawa.client;

import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import id.jawa.feature.business.AutomatedMessages;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.protocol.codec.BinaryNode;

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
        return client.getCatalog(jid, limit, cursor);
    }

    public CompletableFuture<Catalog> getCatalog(String jid) {
        return client.getCatalog(jid);
    }

    /** Lists catalog collections via MEX; null jid means the own catalog. */
    public CompletableFuture<List<CatalogCollection>> getCollections(String jid, int limit) {
        return client.getCollections(jid, limit);
    }

    /** Fetches one catalog product via MEX. */
    public CompletableFuture<CatalogProduct> getProduct(String jid, String productId) {
        return client.getCatalogProduct(jid, productId);
    }

    /** Fetches one catalog collection with its products via MEX. */
    public CompletableFuture<CatalogCollection> getCollection(
            String jid, String collectionId, int limit, String cursor) {
        return client.getCatalogCollection(jid, collectionId, limit, cursor);
    }

    /** Fetches a business profile. */
    public CompletableFuture<BusinessProfile> getProfile(String jid) {
        return client.getBusinessProfile(jid);
    }

    /** Edits the own business profile (delta; null fields untouched). */
    public CompletableFuture<BinaryNode> updateProfile(BusinessStanzas.EditProfile edit) {
        return client.updateBusinessProfile(edit);
    }

    /** Creates/edits a quick reply template. */
    public CompletableFuture<BinaryNode> setQuickReply(String id, String shortcut,
                                                       String message, List<String> keywords) {
        return client.setQuickReply(id, shortcut, message, keywords);
    }

    /** Deletes a quick reply template. */
    public CompletableFuture<BinaryNode> deleteQuickReply(String id) {
        return client.deleteQuickReply(id);
    }

    /** Registers/updates an SMB device agent. */
    public CompletableFuture<BinaryNode> setDeviceAgent(String agentId, String name,
                                                        int deviceId, boolean deleted) {
        return client.setDeviceAgent(agentId, name, deviceId, deleted);
    }

    /** Assigns a chat to an SMB agent; null/blank agent unassigns. */
    public CompletableFuture<BinaryNode> assignChat(String chatJid, String deviceAgentId) {
        return client.assignChat(chatJid, deviceAgentId);
    }

    /** Marks an assigned chat opened/closed for an agent. */
    public CompletableFuture<BinaryNode> setChatAssignmentOpened(String chatJid,
                                                                 String agentId, boolean opened) {
        return client.setChatAssignmentOpened(chatJid, agentId, opened);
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
        return client.handleAutomatedReply(chatJid, inAddressBook);
    }
}
