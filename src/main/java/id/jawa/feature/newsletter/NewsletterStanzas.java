package id.jawa.feature.newsletter;

import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Sha256;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wire stanza builders for newsletter publishing.
 * <p>
 * Channel posts are plaintext protobuf, never Signal-encrypted. Media posts
 * use {@code type="media"} with a {@code mediatype} attribute on the
 * {@code <plaintext>} child and the upload {@code handle} as
 * {@code media_id}; polls use {@code type="poll"} with a
 * {@code <meta polltype="creation|vote"/>} child.
 */
public final class NewsletterStanzas {

    /** Edit attribute for newsletter post edits. */
    public static final String EDIT_NEWSLETTER = "3";
    /** Edit attribute for sender reaction revoke. */
    public static final String EDIT_SENDER_REVOKE = "7";
    /** Edit attribute for admin revoke of a channel post. */
    public static final String EDIT_ADMIN_REVOKE = "8";

    private NewsletterStanzas() {}

    /**
     * Resolves the plaintext {@code mediatype} for a message, or null when it
     * publishes as plain text. Link previews publish as {@code url} and
     * contact cards as {@code vcard}; without the attribute the channel
     * drops the card.
     */
    public static String mediaTypeOf(Wa.Message msg) {
        if (msg == null) return null;
        Wa.Message inner = MessageSecretManager.unwrap(
            id.jawa.feature.media.MediaMessages.unwrapAssociated(msg));
        if (inner.hasImageMessage()) return "image";
        if (inner.hasVideoMessage()) return inner.getVideoMessage().getGifPlayback() ? "gif" : "video";
        if (inner.hasPtvMessage()) return "ptv";
        if (inner.hasAudioMessage()) return inner.getAudioMessage().getPtt() ? "ptt" : "audio";
        if (inner.hasDocumentMessage()) return "document";
        if (inner.hasStickerMessage()) return "sticker";
        if (inner.hasAlbumMessage()) return "collection";
        if (inner.hasStickerPackMessage() || inner.hasAudioStickerPackMessage()) return "sticker_pack";
        if (inner.hasContactMessage() || inner.hasContactsArrayMessage()) return "vcard";
        if (inner.hasExtendedTextMessage()
                && !inner.getExtendedTextMessage().getMatchedText().isEmpty()) return "url";
        return null;
    }

    public static boolean isPollCreation(Wa.Message msg) {
        return msg != null && MessageSecretManager.pollOf(MessageSecretManager.unwrap(msg)) != null;
    }

    /** Builds the publish stanza for a text/media/poll protobuf message. */
    public static BinaryNode messageNode(String newsletterJid, String msgId,
                                         Wa.Message msg, String mediaHandle) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", newsletterJid);
        attrs.put("id", msgId);
        List<BinaryNode> content = new ArrayList<>();
        Map<String, String> meta = new LinkedHashMap<>();
        var association = id.jawa.feature.media.MediaMessages.associationOf(msg);
        if (association != null) {
            meta.put("message_association_type",
                association.getAssociationType().name().toLowerCase(java.util.Locale.ROOT));
        }
        if (isPollCreation(msg)) {
            attrs.put("type", "poll");
            meta.put("polltype", "creation");
            meta.put("contenttype", "text");
            content.add(new BinaryNode("meta", meta, null));
            content.add(new BinaryNode("plaintext", Map.of(), msg.toByteArray()));
        } else {
            String mediaType = mediaTypeOf(msg);
            if (mediaType != null) {
                attrs.put("type", "media");
                if (mediaHandle != null && !mediaHandle.isBlank()) {
                    attrs.put("media_id", mediaHandle);
                }
                if (!meta.isEmpty()) content.add(new BinaryNode("meta", meta, null));
                content.add(new BinaryNode("plaintext",
                    Map.of("mediatype", mediaType), msg.toByteArray()));
            } else {
                attrs.put("type", "text");
                if (!meta.isEmpty()) content.add(new BinaryNode("meta", meta, null));
                content.add(new BinaryNode("plaintext", Map.of(), msg.toByteArray()));
            }
        }
        return new BinaryNode("message", attrs, content);
    }

    /** Edit stanza for an existing channel post (id = original message id). */
    public static BinaryNode editNode(String newsletterJid, String originalMsgId, Wa.Message msg) {
        if (isPollCreation(msg)) {
            throw new IllegalArgumentException("newsletter poll creations cannot be edited");
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", newsletterJid);
        attrs.put("id", originalMsgId);
        attrs.put("edit", EDIT_NEWSLETTER);
        String mediaType = mediaTypeOf(msg);
        List<BinaryNode> content = new ArrayList<>();
        if (mediaType != null) {
            attrs.put("type", "media");
            content.add(new BinaryNode("plaintext",
                Map.of("mediatype", mediaType), msg.toByteArray()));
        } else {
            attrs.put("type", "text");
            content.add(new BinaryNode("plaintext", Map.of(), msg.toByteArray()));
        }
        return new BinaryNode("message", attrs, content);
    }

    /** Admin revoke stanza for a channel post. */
    public static BinaryNode revokeNode(String newsletterJid, String originalMsgId) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", newsletterJid);
        attrs.put("id", originalMsgId);
        attrs.put("type", "text");
        attrs.put("edit", EDIT_ADMIN_REVOKE);
        return new BinaryNode("message", attrs,
            List.of(new BinaryNode("plaintext", Map.of(), (byte[]) null)));
    }

    /** Reaction stanza; a blank code revokes the reaction. */
    public static BinaryNode reactionNode(String newsletterJid, String msgId,
                                          String serverId, String reactionCode) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", newsletterJid);
        attrs.put("type", "reaction");
        attrs.put("server_id", serverId);
        attrs.put("id", msgId);
        boolean revoke = reactionCode == null || reactionCode.isBlank();
        if (revoke) attrs.put("edit", EDIT_SENDER_REVOKE);
        BinaryNode reaction = new BinaryNode("reaction",
            revoke ? Map.of() : Map.of("code", reactionCode), null);
        return new BinaryNode("message", attrs, List.of(reaction));
    }

    /**
     * Poll vote stanza. Each vote payload is the SHA-256 of the option name,
     * matching the vote hashes the server aggregates.
     */
    public static BinaryNode pollVoteNode(String newsletterJid, String msgId,
                                          long parentServerId, List<byte[]> voteHashes) {
        if (voteHashes == null || voteHashes.isEmpty()) {
            throw new IllegalArgumentException("newsletter poll vote requires at least one vote");
        }
        List<BinaryNode> votes = new ArrayList<>();
        for (byte[] hash : voteHashes) {
            votes.add(new BinaryNode("vote", Map.of(), hash));
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", newsletterJid);
        attrs.put("id", msgId);
        attrs.put("server_id", String.valueOf(parentServerId));
        attrs.put("type", "poll");
        return new BinaryNode("message", attrs, List.of(
            new BinaryNode("votes", Map.of(), votes),
            new BinaryNode("meta", Map.of("polltype", "vote"), null)));
    }

    public static byte[] voteHash(String optionName) {
        return Sha256.hash(optionName.getBytes(StandardCharsets.UTF_8));
    }

    public static List<byte[]> voteHashes(List<String> optionNames) {
        List<byte[]> out = new ArrayList<>();
        for (String name : optionNames) out.add(voteHash(name));
        return out;
    }
}
