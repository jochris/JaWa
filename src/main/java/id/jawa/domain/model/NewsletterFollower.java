package id.jawa.domain.model;

/**
 * A follower/subscriber (or admin) of a WhatsApp newsletter channel.
 *
 * @param id Follower identity JID as returned by MEX (may be a LID)
 * @param displayName Display name, or null
 * @param role Role in the channel ("OWNER", "ADMIN", "SUBSCRIBER", ...), or null
 * @param phoneJid Phone-number JID when the server exposes it, or null
 * @param username Username when present, or null
 * @param followTime Epoch seconds when they followed, 0 when unknown
 * @param adminProfileName Admin profile name when they publish under one, or null
 */
public record NewsletterFollower(
    String id,
    String displayName,
    String role,
    String phoneJid,
    String username,
    long followTime,
    String adminProfileName
) {}
