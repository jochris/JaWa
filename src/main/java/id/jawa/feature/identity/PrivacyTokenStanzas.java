package id.jawa.feature.identity;

import id.jawa.domain.model.PrivacyToken;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Builders and parsers for trusted-contact privacy token stanzas. */
public final class PrivacyTokenStanzas {
    private PrivacyTokenStanzas() {}

    public record ReceivedToken(String jid, byte[] token, long timestamp) {}

    public static BinaryNode messageToken(PrivacyToken token) {
        return new BinaryNode("tctoken", Map.of(), token.token());
    }

    public static BinaryNode timestampedToken(PrivacyToken token) {
        return new BinaryNode("tctoken",
            Map.of("t", Long.toString(token.timestamp())), token.token());
    }

    public static BinaryNode issueIq(String iqId, List<String> jids, long now,
                                     Function<String, String> issuanceJid) {
        List<BinaryNode> tokenNodes = new ArrayList<>();
        for (String jid : jids) {
            String target = issuanceJid.apply(jid);
            if (target == null) continue;
            tokenNodes.add(new BinaryNode("token", Map.of(
                "jid", target,
                "t", Long.toString(now),
                "type", "trusted_contact"), null));
        }
        return new BinaryNode("iq", Map.of(
            "id", iqId,
            "type", "set",
            "xmlns", "privacy",
            "to", "s.whatsapp.net"),
            List.of(new BinaryNode("tokens", Map.of(), tokenNodes)));
    }

    public static List<ReceivedToken> parseNotification(BinaryNode node) {
        if (node == null || !"notification".equals(node.tag())
                || !"privacy_token".equals(node.attr("type"))) {
            return List.of();
        }
        String sender = node.attr("sender_lid");
        if (!IdentityManager.validUserJid(sender)) sender = node.attr("from");
        if (!IdentityManager.validUserJid(sender)) return List.of();
        long fallbackTimestamp = parseLong(node.attr("t"));
        return parseTokens(node.child("tokens"), sender, fallbackTimestamp);
    }

    public static List<ReceivedToken> parseIqResult(BinaryNode node) {
        if (node == null || !"iq".equals(node.tag())) return List.of();
        long fallbackTimestamp = parseLong(node.attr("t"));
        List<ReceivedToken> out = new ArrayList<>();
        collectTokens(node, fallbackTimestamp, out);
        return out;
    }

    private static void collectTokens(BinaryNode node, long fallbackTimestamp,
                                      List<ReceivedToken> out) {
        if ("tokens".equals(node.tag())) {
            out.addAll(parseTokens(node, null, fallbackTimestamp));
            return;
        }
        for (BinaryNode child : node.childrenList()) {
            collectTokens(child, fallbackTimestamp, out);
        }
    }

    private static List<ReceivedToken> parseTokens(BinaryNode tokens, String fallbackJid,
                                                   long fallbackTimestamp) {
        if (tokens == null) return List.of();
        List<ReceivedToken> out = new ArrayList<>();
        for (BinaryNode child : tokens.children("token")) {
            if (!"trusted_contact".equals(child.attr("type"))) continue;
            String jid = child.attr("jid");
            if (!IdentityManager.validUserJid(jid)) jid = fallbackJid;
            byte[] token = child.bytesContent();
            long timestamp = parseLong(child.attr("t"));
            if (timestamp <= 0) timestamp = fallbackTimestamp;
            if (IdentityManager.validUserJid(jid) && token != null && token.length > 0
                    && timestamp > 0) {
                out.add(new ReceivedToken(IdentityManager.bare(jid), token, timestamp));
            }
        }
        return out;
    }

    private static long parseLong(String value) {
        if (value == null) return 0;
        try { return Long.parseLong(value); } catch (NumberFormatException e) { return 0; }
    }
}
