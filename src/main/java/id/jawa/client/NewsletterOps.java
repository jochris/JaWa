package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.domain.model.NewsletterAdminInfo;
import id.jawa.domain.model.NewsletterAdminInvite;
import id.jawa.domain.model.NewsletterFollower;
import id.jawa.domain.model.NewsletterMessage;
import id.jawa.domain.model.NewsletterPollVoter;
import id.jawa.domain.model.NewsletterMetadata;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.feature.newsletter.NewsletterStanzas;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

final class NewsletterOps {

    private final JaWaClient c;

    NewsletterOps(JaWaClient c) {
        this.c = c;
    }

    public CompletableFuture<String> sendNewsletterText(
            String newsletterJid, String text) {
        return sendNewsletterMessage(newsletterJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendNewsletterReaction(
            String newsletterJid, String serverId, String reactionCode) {
        String msgId = c.connectionOps.generateMessageId();
        c.messageOps.send(NewsletterStanzas.reactionNode(newsletterJid, msgId, serverId, reactionCode));
        return CompletableFuture.completedFuture(msgId);
    }

    public CompletableFuture<BinaryNode> fetchNewsletterMessages(
            String newsletterJid, int count) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode node = new BinaryNode("iq",
            Map.of(
                "id", iqId,
                "type", "get",
                "xmlns", "newsletter",
                "to", newsletterJid
            ),
            List.of(new BinaryNode("message_updates", Map.of("count", String.valueOf(count)), null)));
        return c.connectionOps.sendIqAsync(node);
    }

    public CompletableFuture<Void> acceptTOSNotice(String noticeId, String stage) {
        BinaryNode notice = new BinaryNode("notice", Map.of("id", noticeId, "stage", stage), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", c.connectionOps.generateMessageId(),
            "type", "set",
            "xmlns", "tos",
            "to", Jid.SERVER_WHATSAPP
        ), List.of(notice));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<String> sendNewsletterMessage(
            String newsletterJid, Wa.Message msg) {
        return sendNewsletterMessage(newsletterJid, msg, null);
    }

    public CompletableFuture<String> sendNewsletterMessage(
            String newsletterJid, Wa.Message msg, String mediaHandle) {
        String msgId = c.connectionOps.generateMessageId();
        c.messageOps.send(NewsletterStanzas.messageNode(newsletterJid, msgId, msg, mediaHandle));
        JaWaClient.LOG.info("Sent newsletter message id={} to={}", msgId, newsletterJid);
        return CompletableFuture.completedFuture(msgId);
    }

    /** Edits an existing newsletter post. Poll creations cannot be edited. */
    public CompletableFuture<String> editNewsletterMessage(
            String newsletterJid, String originalMsgId, Wa.Message msg) {
        c.messageOps.send(NewsletterStanzas.editNode(newsletterJid, originalMsgId, msg));
        return CompletableFuture.completedFuture(originalMsgId);
    }

    /** Admin-revokes (deletes) a newsletter post. */
    public CompletableFuture<String> revokeNewsletterMessage(
            String newsletterJid, String originalMsgId) {
        c.messageOps.send(NewsletterStanzas.revokeNode(newsletterJid, originalMsgId));
        return CompletableFuture.completedFuture(originalMsgId);
    }

    /** Publishes a poll to a newsletter channel. */
    public CompletableFuture<String> sendNewsletterPoll(
            String newsletterJid, String name, List<String> options, int selectableCount) {
        return sendNewsletterMessage(newsletterJid,
            MessageEncoder.pollMessage(name, options, selectableCount));
    }

    /** Votes on a newsletter poll by option names (hashed on the wire). */
    public CompletableFuture<String> voteNewsletterPoll(
            String newsletterJid, long parentServerId, List<String> selectedOptions) {
        String msgId = c.connectionOps.generateMessageId();
        c.messageOps.send(NewsletterStanzas.pollVoteNode(newsletterJid, msgId, parentServerId,
            NewsletterStanzas.voteHashes(selectedOptions)));
        return CompletableFuture.completedFuture(msgId);
    }

    /** Votes on a newsletter poll with raw option vote hashes. */
    public CompletableFuture<String> voteNewsletterPollHashes(
            String newsletterJid, long parentServerId, List<byte[]> voteHashes) {
        String msgId = c.connectionOps.generateMessageId();
        c.messageOps.send(NewsletterStanzas.pollVoteNode(newsletterJid, msgId, parentServerId, voteHashes));
        return CompletableFuture.completedFuture(msgId);
    }

    /**
     * Uploads plaintext media to the newsletter MMS endpoint and publishes it.
     * Channel media is never Signal-encrypted and carries no media key.
     *
     * @param mediaKind image, video, gif, audio, ptt, ptv, document, or sticker
     */
    public CompletableFuture<String> sendNewsletterMedia(
            String newsletterJid, byte[] bytes, String mediaKind, String mimetype,
            String caption) {
        return c.mediaOps.refreshMediaConn().thenCompose(mc -> {
            MediaUploader.Result up;
            try {
                up = MediaUploader.uploadNewsletterPlaintext(mc, bytes, mediaKind, mimetype);
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
            Wa.Message msg = switch (mediaKind) {
                case "image" -> {
                    Wa.Message base = MessageEncoder.imageMessage(up.url(), up.directPath(),
                        null, up.fileSha256(), null, bytes.length, mimetype, caption);
                    var image = base.getImageMessage().toBuilder();
                    if (up.thumbnailDirectPath() != null) {
                        image.setThumbnailDirectPath(up.thumbnailDirectPath());
                    }
                    yield Wa.Message.newBuilder().setImageMessage(image).build();
                }
                case "video", "gif", "ptv" -> {
                    Wa.Message base = MessageEncoder.videoMessage(up.url(), up.directPath(),
                        null, up.fileSha256(), null, bytes.length, mimetype, caption, 0, 0, 0);
                    var video = base.getVideoMessage().toBuilder();
                    if (up.metadataUrl() != null) video.setMetadataUrl(up.metadataUrl());
                    if (up.thumbnailDirectPath() != null) {
                        video.setThumbnailDirectPath(up.thumbnailDirectPath());
                    }
                    if ("gif".equals(mediaKind)) video.setGifPlayback(true);
                    yield "ptv".equals(mediaKind)
                        ? Wa.Message.newBuilder().setPtvMessage(video).build()
                        : Wa.Message.newBuilder().setVideoMessage(video).build();
                }
                case "audio", "ptt" -> MessageEncoder.audioMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, mimetype, 0, "ptt".equals(mediaKind));
                case "document" -> MessageEncoder.documentMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, mimetype, caption, null);
                case "sticker" -> MessageEncoder.stickerMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, false);
                default -> throw new IllegalArgumentException(
                    "unsupported newsletter media kind: " + mediaKind);
            };
            return sendNewsletterMessage(newsletterJid, msg, up.handle());
        });
    }

    public CompletableFuture<Long> subscribeNewsletterLiveUpdates(String newsletterJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode liveNode = new BinaryNode("live_updates", Map.of(), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", newsletterJid, "type", "set", "xmlns", "newsletter", "id", iqId),
            List.of(liveNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode child = resp.child("live_updates");
            if (child != null) {
                String dStr = child.attr("duration");
                if (dStr != null) {
                    try {
                        return Long.parseLong(dStr);
                    } catch (Exception ignored) {}
                }
            }
            return 0L;
        });
    }

    public CompletableFuture<Void> markNewsletterViewed(String newsletterJid, List<Long> serverIds) {
        List<BinaryNode> items = new ArrayList<>();
        for (Long id : serverIds) {
            items.add(new BinaryNode("item", Map.of("server_id", String.valueOf(id)), null));
        }
        BinaryNode listNode = new BinaryNode("list", Map.of(), items);
        BinaryNode receiptNode = new BinaryNode("receipt",
            Map.of("to", newsletterJid, "type", "view", "id", c.connectionOps.generateMessageId()),
            List.of(listNode));
        c.messageOps.send(receiptNode);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<List<NewsletterMessage>>
            getNewsletterMessages(String newsletterJid, int count, Long beforeServerId) {
        String iqId = c.connectionOps.newIqId();
        Map<String, String> attrs = new HashMap<>();
        attrs.put("type", "jid");
        attrs.put("jid", newsletterJid);
        if (count > 0) {
            attrs.put("count", String.valueOf(count));
        }
        if (beforeServerId != null && beforeServerId > 0) {
            attrs.put("before", String.valueOf(beforeServerId));
        }
        BinaryNode q = new BinaryNode("messages", attrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "newsletter", "id", iqId),
            List.of(q));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            List<NewsletterMessage> list = new ArrayList<>();
            BinaryNode msgsNode = resp.child("messages");
            if (msgsNode == null) return list;
            for (BinaryNode msgNode : msgsNode.children("message")) {
                long serverId = 0L;
                try {
                    String s = msgNode.attr("server_id");
                    if (s != null) serverId = Long.parseLong(s);
                } catch (Exception ignored) {}
                String msgId = msgNode.attr("id");
                String type = msgNode.attr("type");
                long timestamp = 0L;
                try {
                    String t = msgNode.attr("t");
                    if (t != null) timestamp = Long.parseLong(t);
                } catch (Exception ignored) {}
                int viewsCount = 0;
                BinaryNode viewsNode = msgNode.child("views_count");
                if (viewsNode != null) {
                    try {
                        String c = viewsNode.attr("count");
                        if (c != null) viewsCount = Integer.parseInt(c);
                    } catch (Exception ignored) {}
                }
                Map<String, Integer> reactions = new HashMap<>();
                BinaryNode reactsNode = msgNode.child("reactions");
                if (reactsNode != null) {
                    for (BinaryNode r : reactsNode.children("reaction")) {
                        String code = r.attr("code");
                        int rCount = 0;
                        try {
                            String c = r.attr("count");
                            if (c != null) rCount = Integer.parseInt(c);
                        } catch (Exception ignored) {}
                        if (code != null) reactions.put(code, rCount);
                    }
                }
                Wa.Message protoMsg = null;
                BinaryNode pt = msgNode.child("plaintext");
                if (pt != null && pt.bytesContent() != null) {
                    try {
                        protoMsg = Wa.Message.parseFrom(pt.bytesContent());
                    } catch (Exception ignored) {}
                }
                java.util.function.Function<String, Integer> countOf = tag -> {
                    BinaryNode n = msgNode.child(tag);
                    if (n == null || n.attr("count") == null) return null;
                    try { return Integer.parseInt(n.attr("count")); }
                    catch (Exception e) { return null; }
                };
                Map<String, Integer> votes = new HashMap<>();
                BinaryNode votesNode = msgNode.child("votes");
                if (votesNode != null) {
                    for (BinaryNode vote : votesNode.children("vote")) {
                        try {
                            votes.put(java.util.HexFormat.of().formatHex(vote.bytesContent()),
                                Integer.parseInt(vote.attr("count")));
                        } catch (Exception ignored) {}
                    }
                }
                Map<String, String> meta = new HashMap<>();
                String adminId = null, adminName = null, adminPicture = null;
                BinaryNode metaNode = msgNode.child("meta");
                if (metaNode != null) {
                    meta.putAll(metaNode.attrs());
                    BinaryNode admin = metaNode.child("admin_profile");
                    if (admin != null) {
                        adminId = admin.attr("id");
                        BinaryNode name = admin.child("name");
                        if (name != null) adminName = name.textContent();
                        BinaryNode picture = admin.child("picture");
                        if (picture != null) adminPicture = picture.attr("direct_path");
                    }
                }
                list.add(new NewsletterMessage(
                    serverId, msgId, type, timestamp, viewsCount, reactions, protoMsg,
                    msgNode.attr("edit"),
                    "true".equals(msgNode.attr("is_sender")),
                    countOf.apply("forwards_count"),
                    countOf.apply("responses_count"),
                    votes, meta, adminId, adminName, adminPicture
                ));
            }
            return list;
        });
    }

    public CompletableFuture<Void> followNewsletter(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.JOIN, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<Void> unfollowNewsletter(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.LEAVE, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<Void> toggleMuteNewsletter(String newsletterJid, boolean mute) {
        return toggleMuteNewsletter(newsletterJid, false, mute);
    }

    /** Mutes follower or admin activity notifications for a channel. */
    public CompletableFuture<Void> toggleMuteNewsletter(
            String newsletterJid, boolean adminActivity, boolean mute) {
        return c.connectionOps.sendMexQuery(NewsletterMex.UPDATE_USER_SETTING,
            NewsletterMex.muteVars(newsletterJid, adminActivity, mute)).thenApply(resp -> null);
    }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfo(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH, NewsletterMex.fetchVars(newsletterJid, false))
            .thenApply(json -> NewsletterMex.parseMetadata(json, newsletterJid));
    }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfoWithInvite(String inviteCodeOrUrl) {
        String code = inviteCodeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH, NewsletterMex.fetchVars(code, true))
            .thenApply(json -> NewsletterMex.parseMetadata(json, null));
    }

    /**
     * Creates a newsletter channel owned by the current account. The
     * newsletter-creation TOS notice is accepted first on a best-effort basis.
     */
    public CompletableFuture<NewsletterMetadata> createNewsletter(
            String name, String description, byte[] pictureJpeg) {
        return acceptTOSNotice("20601218", "5")
            .handle((ok, err) -> null)
            .thenCompose(ignored -> c.connectionOps.sendMexQuery(NewsletterMex.CREATE,
                NewsletterMex.createVars(name, description, pictureJpeg)))
            .thenApply(json -> {
                NewsletterMetadata meta = NewsletterMex.parseMetadata(json, null);
                if (meta == null) {
                    throw new IllegalStateException("newsletter create returned no envelope");
                }
                return meta;
            });
    }

    public CompletableFuture<NewsletterMetadata> createNewsletter(String name, String description) {
        return createNewsletter(name, description, null);
    }

    public CompletableFuture<Void> deleteNewsletter(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.DELETE, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<NewsletterAdminInfo> getNewsletterAdminInfo(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_ADMIN_INFO,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parseAdminInfo);
    }

    public CompletableFuture<Set<String>> getNewsletterAdminCapabilities(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_ADMIN_CAPABILITIES,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parseAdminCapabilities);
    }

    public CompletableFuture<List<NewsletterFollower>> getNewsletterFollowers(
            String newsletterJid, int count) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_FOLLOWERS,
            NewsletterMex.followersVars(newsletterJid, count))
            .thenApply(NewsletterMex::parseFollowers);
    }

    public CompletableFuture<List<String>> getNewsletterPendingAdminInvites(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_PENDING_INVITES,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parsePendingInvites);
    }

    public CompletableFuture<NewsletterAdminInvite> inviteNewsletterAdmin(
            String newsletterJid, String userJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.CREATE_ADMIN_INVITE,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid))
            .thenApply(NewsletterMex::parseAdminInvite);
    }

    public CompletableFuture<Void> acceptNewsletterAdminInvite(String newsletterJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.ACCEPT_ADMIN_INVITE,
            NewsletterMex.newsletterIdVars(newsletterJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> revokeNewsletterAdminInvite(
            String newsletterJid, String userJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.REVOKE_ADMIN_INVITE,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> demoteNewsletterAdmin(String newsletterJid, String userJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.DEMOTE_ADMIN,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> changeNewsletterOwner(String newsletterJid, String userJid) {
        return c.connectionOps.sendMexQuery(NewsletterMex.CHANGE_OWNER,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    /** Voters for one poll option, keyed by the base64 vote hash sent. */
    public CompletableFuture<Map<String, List<NewsletterPollVoter>>> getNewsletterPollVoters(
            String newsletterJid, long serverId, String optionName, int limit) {
        String voteHash = java.util.Base64.getEncoder().encodeToString(
            NewsletterStanzas.voteHash(optionName));
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_POLL_VOTERS,
            NewsletterMex.pollVotersVars(newsletterJid, serverId, voteHash, limit))
            .thenApply(NewsletterMex::parsePollVoters);
    }

    /** Reaction code to sender identity JIDs for one channel post. */
    public CompletableFuture<Map<String, List<String>>> getNewsletterReactionSenders(
            String newsletterJid, long serverId) {
        return c.connectionOps.sendMexQuery(NewsletterMex.FETCH_REACTION_SENDERS,
            NewsletterMex.reactionSendersVars(newsletterJid, serverId))
            .thenApply(NewsletterMex::parseReactionSenders);
    }
}
