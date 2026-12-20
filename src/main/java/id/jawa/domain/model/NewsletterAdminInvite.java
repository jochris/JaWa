package id.jawa.domain.model;

/**
 * Result of creating a newsletter admin invite.
 *
 * @param inviteId Invite identifier, or null
 * @param expirationTime Epoch seconds when the invite expires, 0 when unknown
 */
public record NewsletterAdminInvite(
    String inviteId,
    long expirationTime
) {}
