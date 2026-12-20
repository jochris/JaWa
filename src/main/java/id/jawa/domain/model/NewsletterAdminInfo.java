package id.jawa.domain.model;

/**
 * Admin-side information about a newsletter the current account administers.
 *
 * @param adminCount Number of admins, 0 when unknown
 * @param adminProfileName Own admin profile name, or null
 * @param adminProfilePicturePath Direct path of the admin profile picture, or null
 */
public record NewsletterAdminInfo(
    int adminCount,
    String adminProfileName,
    String adminProfilePicturePath
) {}
