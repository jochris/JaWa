package id.jawa.domain.model;

/**
 * Represents a child discussion group linked under a parent WhatsApp Community.
 *
 * @param jid Subgroup identifier (e.g. 12345@g.us)
 * @param subject Subgroup name or title
 * @param nameSetAt Epoch timestamp seconds when subgroup name was updated
 * @param defaultSubGroup True if this is the community primary announcement subgroup
 * @param hidden True if hidden from the community group list for non-members
 * @param generalChat True if this is the community general chat subgroup
 */
public record CommunitySubGroup(
    String jid,
    String subject,
    long nameSetAt,
    boolean defaultSubGroup,
    boolean hidden,
    boolean generalChat
) {
    public CommunitySubGroup(String jid, String subject, long nameSetAt,
                             boolean defaultSubGroup) {
        this(jid, subject, nameSetAt, defaultSubGroup, false, false);
    }
}
