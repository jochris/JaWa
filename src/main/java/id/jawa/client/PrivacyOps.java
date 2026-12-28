package id.jawa.client;

import id.jawa.domain.model.Blocklist;
import id.jawa.domain.model.BlocklistItem;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.model.PrivacySettings;
import id.jawa.domain.model.StatusPrivacy;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.identity.PrivacyTokenStanzas;
import id.jawa.feature.status.StatusMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

final class PrivacyOps {

    private final JaWaClient c;

    PrivacyOps(JaWaClient c) {
        this.c = c;
    }

    public Optional<PrivacyToken> validPrivacyToken(String jid) {
        return c.identityManager.validPrivacyToken(jid);
    }

    public int pruneExpiredPrivacyTokens() {
        return c.identityManager.pruneExpiredPrivacyTokens();
    }

    boolean privacyTokenEligible(String jid) {
        return IdentityManager.isRegularUser(jid) && !c.identityOps.isOwnJid(jid);
    }

    /**
     * Requests trusted-contact token issuance for contacts whose sender-side
     * bucket has rolled over. Returns how many contacts were requested.
     */
    public CompletableFuture<Integer> issuePrivacyTokens(Collection<String> jids) {
        long now = System.currentTimeMillis() / 1000L;
        List<String> targets = new ArrayList<>();
        for (String jid : jids) {
            if (!privacyTokenEligible(jid) || !c.identityManager.shouldIssuePrivacyToken(jid, now)) {
                continue;
            }
            String key = c.identityManager.tokenStorageJid(jid);
            if (key != null && c.privacyTokenIssuanceInFlight.add(key)) targets.add(jid);
        }
        if (targets.isEmpty()) return CompletableFuture.completedFuture(0);
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = PrivacyTokenStanzas.issueIq(iqId, targets, now, jid -> {
            String bare = IdentityManager.bare(jid);
            if (IdentityManager.isLid(bare)) {
                return c.identityManager.pnForLid(bare).orElse(bare);
            }
            return bare;
        });
        return c.connectionOps.sendIqAsync(iq).handle((resp, err) -> {
            try {
                if (err != null || resp == null || "error".equals(resp.attr("type"))) {
                    JaWaClient.LOG.debug("Privacy token issuance failed for {}", targets);
                    return 0;
                }
                for (var received : PrivacyTokenStanzas.parseIqResult(resp)) {
                    c.identityManager.storePrivacyToken(
                        received.jid(), received.token(), received.timestamp());
                }
                for (String target : targets) {
                    c.identityManager.recordTokenIssuance(target, now);
                }
                return targets.size();
            } finally {
                for (String target : targets) {
                    String key = c.identityManager.tokenStorageJid(target);
                    if (key != null) c.privacyTokenIssuanceInFlight.remove(key);
                }
            }
        });
    }

    void issuePrivacyTokenAfterDm(String jid, Wa.Message msg) {
        if (msg != null && msg.hasProtocolMessage()) return;
        if (!privacyTokenEligible(jid)) return;
        issuePrivacyTokens(List.of(jid)).exceptionally(err -> {
            JaWaClient.LOG.debug("Background privacy token issuance failed for {}", jid, err);
            return 0;
        });
    }

    CompletableFuture<String> sendStatusWithPrivacyAudience(Wa.Message message) {
        return getStatusPrivacy().thenCompose(rules -> {
            StatusPrivacy rule = rules.stream()
                .filter(StatusPrivacy::isDefault)
                .findFirst()
                .orElse(rules.isEmpty() ? null : rules.get(0));
            if (rule == null || !"whitelist".equalsIgnoreCase(rule.type())
                    || rule.list() == null || rule.list().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "status audience is not a non-empty whitelist; pass audienceJids explicitly"));
            }
            return c.profileOps.sendStatus(message,
                StatusMessages.StatusSendOptions.audience(rule.list()));
        });
    }

    /**
     * Sets who can view Status updates. Sends the Status-audience IQ and,
     * when persistent app-state storage is configured, the matching
     * status_privacy app-state mutation for other devices.
     */
    public CompletableFuture<Void> setStatusPrivacy(
            String type, List<String> userJids) {
        String normalized = StatusMessages.normalizePrivacyType(type);
        List<String> users = userJids == null ? List.of() : userJids;
        return setStatusPrivacyIq(normalized, users).thenCompose(ignored -> {
            if (c.appStateManager == null) return CompletableFuture.completedFuture(null);
            return c.retryOps.writeAppState(AppStateActions.statusPrivacy(normalized, users))
                .handle((resp, error) -> {
                    if (error != null) {
                        JaWaClient.LOG.warn("Status privacy IQ succeeded but app-state sync failed: {}",
                            error.toString());
                    }
                    return null;
                });
        });
    }

    /** Raw Status-audience privacy setter IQ only. */
    public CompletableFuture<Void> setStatusPrivacyIq(
            String type, List<String> userJids) {
        BinaryNode iq = StatusMessages.statusPrivacySetterIq(
            c.connectionOps.newIqId(), type, userJids);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(
                    "Failed to set status privacy: " + resp);
            }
        });
    }

    /** App-state Status privacy mutation only. */
    public CompletableFuture<BinaryNode> syncStatusPrivacy(
            String mode, List<String> userJids) {
        return c.retryOps.writeAppState(AppStateActions.statusPrivacy(mode, userJids));
    }

    public CompletableFuture<BinaryNode> updateBlockStatus(String targetJid, boolean block) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode item = new BinaryNode("item", Map.of("action", block ? "block" : "unblock", "jid", targetJid), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "blocklist", "id", iqId),
            List.of(item));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<List<String>> fetchBlockList() {
        return getBlocklist().thenApply(bl -> {
            List<String> list = new ArrayList<>();
            for (var item : bl.items()) {
                list.add(item.lid() != null ? item.lid() : item.pn());
            }
            return list;
        });
    }

    public CompletableFuture<Blocklist> getBlocklist(String dhash) {
        String iqId = c.connectionOps.newIqId();
        List<BinaryNode> content = null;
        if (dhash != null && !dhash.isBlank()) {
            content = List.of(new BinaryNode("item", Map.of("dhash", dhash), null));
        }
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "blocklist", "id", iqId),
            content);
        return c.connectionOps.sendIqAsync(iq).thenApply(this::parseBlocklistNode);
    }

    public CompletableFuture<Blocklist> getBlocklist() {
        return getBlocklist(null);
    }

    public CompletableFuture<Blocklist> updateBlocklist(String jid, boolean block) {
        String iqId = c.connectionOps.newIqId();
        String targetJid = jid.contains("@") ? jid : jid + "@s.whatsapp.net";
        Map<String, String> itemAttrs = new HashMap<>();
        itemAttrs.put("jid", targetJid);
        itemAttrs.put("action", block ? "block" : "unblock");
        BinaryNode item = new BinaryNode("item", itemAttrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "blocklist", "id", iqId),
            List.of(item));
        return c.connectionOps.sendIqAsync(iq).thenApply(this::parseBlocklistNode);
    }

    Blocklist parseBlocklistNode(BinaryNode resp) {
        BinaryNode listNode = resp.child("list");
        if (listNode == null) {
            return new Blocklist(null, null, List.of());
        }
        String dhash = listNode.attr("dhash");
        String addressingMode = listNode.attr("addressing_mode");
        List<BlocklistItem> items = new ArrayList<>();
        for (var item : listNode.childrenList()) {
            if ("item".equals(item.tag()) && item.attr("jid") != null) {
                String itemJid = item.attr("jid");
                String pnJid = item.attr("pn_jid");
                boolean active = "true".equalsIgnoreCase(item.attr("active"));
                c.identityOps.learnIdentityPair(itemJid, pnJid, LidMapping.Source.BLOCKLIST);
                items.add(new BlocklistItem(itemJid, pnJid, active));
            }
        }
        return new Blocklist(dhash, addressingMode, items);
    }

    public CompletableFuture<List<StatusPrivacy>> getStatusPrivacy() {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "status", "id", iqId),
            List.of(new BinaryNode("privacy", Map.of(), null)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode privacyNode = resp.child("privacy");
            if (privacyNode == null) return List.of();
            List<StatusPrivacy> list = new ArrayList<>();
            for (BinaryNode child : privacyNode.childrenList()) {
                if (!"list".equals(child.tag())) continue;
                String type = child.attr("type");
                boolean isDefault = "true".equalsIgnoreCase(child.attr("default"));
                List<String> users = new ArrayList<>();
                for (BinaryNode u : child.childrenList()) {
                    if ("user".equals(u.tag()) && u.attr("jid") != null) {
                        users.add(u.attr("jid"));
                    }
                }
                list.add(new StatusPrivacy(type, isDefault, users));
            }
            return list;
        });
    }

    public CompletableFuture<PrivacySettings> getPrivacySettings() {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "get",
            "xmlns", "privacy"
        ), List.of(new BinaryNode("privacy", Map.of(), null)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode privacy = resp.child("privacy");
            Map<String, String> map = new LinkedHashMap<>();
            if (privacy != null) {
                for (BinaryNode child : privacy.childrenList()) {
                    if ("category".equals(child.tag())) {
                        String name = child.attr("name");
                        String val = child.attr("value");
                        if (name != null && val != null) map.put(name, val);
                    }
                }
            }
            return new PrivacySettings(
                map.getOrDefault("groupadd", ""),
                map.getOrDefault("last", ""),
                map.getOrDefault("status", ""),
                map.getOrDefault("profile", ""),
                map.getOrDefault("readreceipts", ""),
                map.getOrDefault("online", ""),
                map.getOrDefault("calladd", ""),
                map
            );
        });
    }

    public CompletableFuture<Void> setPrivacySetting(String category, String value) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode catNode = new BinaryNode("category", Map.of(
            "name", category,
            "value", value
        ), null);
        BinaryNode privacyNode = new BinaryNode("privacy", Map.of(), List.of(catNode));
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "privacy"
        ), List.of(privacyNode));
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("Failed to set privacy setting: " + resp);
            }
        });
    }
}
