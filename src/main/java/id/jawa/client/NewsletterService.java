package id.jawa.client;

import id.jawa.domain.model.NewsletterAdminInfo;
import id.jawa.domain.model.NewsletterAdminInvite;
import id.jawa.domain.model.NewsletterFollower;
import id.jawa.domain.model.NewsletterMessage;
import id.jawa.domain.model.NewsletterMetadata;
import id.jawa.domain.model.NewsletterPollVoter;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Service managing WhatsApp channels (newsletters), subscriptions, updates, and MEX queries.
 */
public final class NewsletterService {

    private final JaWaClient client;

    NewsletterService(JaWaClient client) {
        this.client = client;
    }

    /**
     * Publishes a plain text broadcast to a newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID (e.g. 12345@newsletter)
     * @param text Broadcast text content
     * @return CompletableFuture resolving to the sent message ID
     */
    public CompletableFuture<String> sendText(String newsletterJid, String text) {
        return client.newsletterOps.sendNewsletterText(newsletterJid, text);
    }

    /**
     * Publishes a structured Protobuf message to a newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @param msg Structured Wa.Message payload
     * @return CompletableFuture resolving to the sent message ID
     */
    public CompletableFuture<String> sendMessage(String newsletterJid, Wa.Message msg) {
        return client.newsletterOps.sendNewsletterMessage(newsletterJid, msg);
    }

    /**
     * Sends an emoji reaction to a specific post in a newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @param serverId Server message sequence ID of the post
     * @param reactionCode Emoji reaction string (e.g. "👍", "❤️")
     * @return CompletableFuture resolving to reaction message ID
     */
    public CompletableFuture<String> sendReaction(String newsletterJid, String serverId, String reactionCode) {
        return client.newsletterOps.sendNewsletterReaction(newsletterJid, serverId, reactionCode);
    }

    /**
     * Fetches raw binary stanza containing recent posts from a newsletter.
     *
     * @param newsletterJid Newsletter channel JID
     * @param count Maximum number of messages to retrieve
     * @return CompletableFuture resolving to response BinaryNode
     */
    public CompletableFuture<BinaryNode> fetchMessages(String newsletterJid, int count) {
        return client.newsletterOps.fetchNewsletterMessages(newsletterJid, count);
    }

    /**
     * Subscribes to real-time live stanza updates for a newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @return CompletableFuture resolving to expiration timestamp
     */
    public CompletableFuture<Long> subscribeLiveUpdates(String newsletterJid) {
        return client.newsletterOps.subscribeNewsletterLiveUpdates(newsletterJid);
    }

    /**
     * Sends view telemetry receipts for a batch of newsletter messages.
     *
     * @param newsletterJid Newsletter channel JID
     * @param serverIds List of post server sequence IDs viewed
     * @return CompletableFuture completing when receipts are sent
     */
    public CompletableFuture<Void> markViewed(String newsletterJid, List<Long> serverIds) {
        return client.newsletterOps.markNewsletterViewed(newsletterJid, serverIds);
    }

    /**
     * Fetches historical messages from a newsletter with pagination.
     *
     * @param newsletterJid Newsletter channel JID
     * @param count Maximum number of messages to fetch
     * @param beforeServerId Server sequence ID boundary for older posts, or null
     * @return CompletableFuture resolving to list of NewsletterMessage
     */
    public CompletableFuture<List<NewsletterMessage>> getMessages(String newsletterJid, int count, Long beforeServerId) {
        return client.newsletterOps.getNewsletterMessages(newsletterJid, count, beforeServerId);
    }

    /**
     * Fetches the most recent messages from a newsletter.
     *
     * @param newsletterJid Newsletter channel JID
     * @param count Maximum number of messages to fetch
     * @return CompletableFuture resolving to list of NewsletterMessage
     */
    public CompletableFuture<List<NewsletterMessage>> getMessages(String newsletterJid, int count) {
        return client.newsletterOps.getNewsletterMessages(newsletterJid, count, null);
    }

    /**
     * Follows a WhatsApp newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @return CompletableFuture completing when follow request succeeds
     */
    public CompletableFuture<Void> follow(String newsletterJid) {
        return client.newsletterOps.followNewsletter(newsletterJid);
    }

    /**
     * Unfollows a WhatsApp newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @return CompletableFuture completing when unfollow request succeeds
     */
    public CompletableFuture<Void> unfollow(String newsletterJid) {
        return client.newsletterOps.unfollowNewsletter(newsletterJid);
    }

    /**
     * Mutes or unmutes notification alerts for a newsletter channel.
     *
     * @param newsletterJid Newsletter channel JID
     * @param mute True to mute, false to unmute
     * @return CompletableFuture completing when updated
     */
    public CompletableFuture<Void> toggleMute(String newsletterJid, boolean mute) {
        return client.newsletterOps.toggleMuteNewsletter(newsletterJid, mute);
    }

    /**
     * Fetches metadata for a newsletter by its JID via MEX GraphQL.
     *
     * @param newsletterJid Newsletter channel JID
     * @return CompletableFuture resolving to NewsletterMetadata
     */
    public CompletableFuture<NewsletterMetadata> getInfo(String newsletterJid) {
        return client.newsletterOps.getNewsletterInfo(newsletterJid);
    }

    /**
     * Fetches metadata for a newsletter using an invite code or wa.me/channel link.
     *
     * @param inviteCodeOrUrl Channel invite code or full URL
     * @return CompletableFuture resolving to NewsletterMetadata
     */
    public CompletableFuture<NewsletterMetadata> getInfoWithInvite(String inviteCodeOrUrl) {
        return client.newsletterOps.getNewsletterInfoWithInvite(inviteCodeOrUrl);
    }

    /**
     * Executes a raw Meta MEX GraphQL query against WhatsApp servers.
     *
     * @param queryId Meta MEX operation query ID string
     * @param jsonVariables JSON variables string
     * @return CompletableFuture resolving to JSON result payload string
     */
    public CompletableFuture<String> sendMexQuery(String queryId, String jsonVariables) {
        return client.connectionOps.sendMexQuery(queryId, jsonVariables);
    }

    /**
     * Acknowledges acceptance of a Meta Terms of Service notice.
     *
     * @param noticeId Notice identifier
     * @param stage Notice funnel stage number
     * @return CompletableFuture completing when acknowledged
     */
    public CompletableFuture<Void> acceptTOSNotice(String noticeId, String stage) {
        return client.newsletterOps.acceptTOSNotice(noticeId, stage);
    }

    /**
     * Acknowledges standard WhatsApp Newsletter Terms of Service notice.
     *
     * @return CompletableFuture completing when acknowledged
     */
    public CompletableFuture<Void> acceptNewsletterTOSNotice() {
        return client.newsletterOps.acceptTOSNotice("20601218", "5");
    }

    /** Creates a channel owned by the current account (TOS auto-accepted). */
    public CompletableFuture<NewsletterMetadata> create(String name, String description, byte[] pictureJpeg) {
        return client.newsletterOps.createNewsletter(name, description, pictureJpeg);
    }

    public CompletableFuture<NewsletterMetadata> create(String name, String description) {
        return client.newsletterOps.createNewsletter(name, description);
    }

    /** Edits channel fields; null leaves a field untouched. */
    public CompletableFuture<NewsletterMetadata> update(String newsletterJid, String name,
            String description, byte[] pictureJpeg, boolean removePicture,
            String reactionCodesSetting) {
        return client.updateNewsletter(newsletterJid, name, description,
            pictureJpeg, removePicture, reactionCodesSetting);
    }

    public CompletableFuture<Void> delete(String newsletterJid) {
        return client.newsletterOps.deleteNewsletter(newsletterJid);
    }

    public CompletableFuture<NewsletterAdminInfo> adminInfo(String newsletterJid) {
        return client.newsletterOps.getNewsletterAdminInfo(newsletterJid);
    }

    public CompletableFuture<Set<String>> adminCapabilities(String newsletterJid) {
        return client.newsletterOps.getNewsletterAdminCapabilities(newsletterJid);
    }

    public CompletableFuture<List<NewsletterFollower>> followers(String newsletterJid, int count) {
        return client.newsletterOps.getNewsletterFollowers(newsletterJid, count);
    }

    public CompletableFuture<List<String>> pendingAdminInvites(String newsletterJid) {
        return client.newsletterOps.getNewsletterPendingAdminInvites(newsletterJid);
    }

    public CompletableFuture<NewsletterAdminInvite> inviteAdmin(String newsletterJid, String userJid) {
        return client.newsletterOps.inviteNewsletterAdmin(newsletterJid, userJid);
    }

    public CompletableFuture<Void> acceptAdminInvite(String newsletterJid) {
        return client.newsletterOps.acceptNewsletterAdminInvite(newsletterJid);
    }

    public CompletableFuture<Void> revokeAdminInvite(String newsletterJid, String userJid) {
        return client.newsletterOps.revokeNewsletterAdminInvite(newsletterJid, userJid);
    }

    public CompletableFuture<Void> demoteAdmin(String newsletterJid, String userJid) {
        return client.newsletterOps.demoteNewsletterAdmin(newsletterJid, userJid);
    }

    public CompletableFuture<Void> changeOwner(String newsletterJid, String userJid) {
        return client.newsletterOps.changeNewsletterOwner(newsletterJid, userJid);
    }

    /** Publishes a poll to the channel. */
    public CompletableFuture<String> sendPoll(String newsletterJid, String name,
            List<String> options, int selectableCount) {
        return client.newsletterOps.sendNewsletterPoll(newsletterJid, name, options, selectableCount);
    }

    /** Votes on a channel poll by option names. */
    public CompletableFuture<String> votePoll(String newsletterJid, long parentServerId,
            List<String> selectedOptions) {
        return client.voteNewsletterPoll(newsletterJid, parentServerId, selectedOptions);
    }

    public CompletableFuture<Map<String, List<NewsletterPollVoter>>> pollVoters(
            String newsletterJid, long serverId, String optionName, int limit) {
        return client.newsletterOps.getNewsletterPollVoters(newsletterJid, serverId, optionName, limit);
    }

    public CompletableFuture<Map<String, List<String>>> reactionSenders(
            String newsletterJid, long serverId) {
        return client.newsletterOps.getNewsletterReactionSenders(newsletterJid, serverId);
    }

    /**
     * Uploads plaintext media to the newsletter MMS endpoint and publishes it.
     * Kind is image, video, gif, audio, ptt, ptv, document, or sticker.
     */
    public CompletableFuture<String> sendMedia(String newsletterJid, byte[] bytes,
            String mediaKind, String mimetype, String caption) {
        return client.newsletterOps.sendNewsletterMedia(newsletterJid, bytes, mediaKind, mimetype, caption);
    }

    public CompletableFuture<String> editMessage(String newsletterJid, String originalMsgId,
            Wa.Message msg) {
        return client.newsletterOps.editNewsletterMessage(newsletterJid, originalMsgId, msg);
    }

    public CompletableFuture<String> revokeMessage(String newsletterJid, String originalMsgId) {
        return client.revokeNewsletterMessage(newsletterJid, originalMsgId);
    }
}
