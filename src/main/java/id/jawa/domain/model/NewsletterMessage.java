package id.jawa.domain.model;

import id.jawa.proto.Wa;

import java.util.List;
import java.util.Map;

/** A message published in a WhatsApp newsletter channel. */
public record NewsletterMessage(
    long serverId,
    String messageId,
    String type,
    long timestamp,
    int viewsCount,
    Map<String, Integer> reactionCounts,
    Wa.Message message,
    String edit,
    boolean sender,
    Integer forwardsCount,
    Integer responsesCount,
    Map<String, Integer> voteCounts,
    Map<String, String> meta,
    String adminProfileId,
    String adminProfileName,
    String adminProfilePictureDirectPath
) {
    public NewsletterMessage(long serverId, String messageId, String type,
                             long timestamp, int viewsCount,
                             Map<String, Integer> reactionCounts,
                             Wa.Message message) {
        this(serverId, messageId, type, timestamp, viewsCount, reactionCounts,
            message, null, false, null, null, Map.of(), Map.of(), null, null, null);
    }
}
