package id.jawa.feature.community;

import id.jawa.domain.model.CommunitySubGroup;
import id.jawa.domain.model.Jid;
import id.jawa.protocol.codec.BinaryNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Wire builders and parsers for WhatsApp Communities.
 *
 * <p>A community is a parent group: creation is a normal {@code w:g2} group
 * create carrying a {@code parent} child, and the server creates the linked
 * announcement (default) subgroup automatically. Subgroups point back with
 * {@code linked_parent}; a subgroup created or linked with a
 * {@code hidden_group} marker is hidden from the community group list for
 * non-members. Visibility is chosen when the group is created/linked and
 * cannot be changed afterwards without unlinking and re-linking.
 */
public final class CommunityStanzas {

    /** Default membership approval mode WhatsApp assigns to new communities. */
    public static final String APPROVAL_REQUEST_REQUIRED = "request_required";

    private CommunityStanzas() {}

    /**
     * Options for creating a community.
     *
     * @param description optional community description, may be null
     * @param membershipApprovalRequired default approval mode for subgroups
     * @param allowNonAdminSubGroupCreation whether members may create subgroups
     * @param createGeneralChat whether to create the general chat subgroup
     */
    public record CreateOptions(
        String description,
        boolean membershipApprovalRequired,
        boolean allowNonAdminSubGroupCreation,
        boolean createGeneralChat
    ) {
        /** WhatsApp defaults: approval required, members may create subgroups, general chat on. */
        public static CreateOptions defaults(String description) {
            return new CreateOptions(description, true, true, true);
        }
    }

    public static BinaryNode createCommunityIq(String iqId, String subject,
                                               String createKey, String descriptionId,
                                               CreateOptions options) {
        Objects.requireNonNull(subject, "subject");
        CreateOptions opts = options == null ? CreateOptions.defaults(null) : options;
        List<BinaryNode> children = new ArrayList<>();
        if (opts.description() != null && !opts.description().isBlank()) {
            BinaryNode body = new BinaryNode("body", Map.of(),
                opts.description().getBytes(StandardCharsets.UTF_8));
            children.add(new BinaryNode("description",
                Map.of("id", descriptionId == null ? createKey : descriptionId),
                List.of(body)));
        }
        Map<String, String> parentAttrs = opts.membershipApprovalRequired()
            ? Map.of("default_membership_approval_mode", APPROVAL_REQUEST_REQUIRED)
            : Map.of();
        children.add(new BinaryNode("parent", parentAttrs, null));
        if (opts.allowNonAdminSubGroupCreation()) {
            children.add(BinaryNode.of("allow_non_admin_sub_group_creation"));
        }
        if (opts.createGeneralChat()) {
            children.add(BinaryNode.of("create_general_chat"));
        }
        BinaryNode create = new BinaryNode("create",
            Map.of("subject", subject, "key", createKey), children);
        return iq(iqId, Jid.SERVER_GROUP, create);
    }

    public static BinaryNode createSubGroupIq(String iqId, String subject,
                                              List<String> participantBareJids,
                                              String communityJid, boolean hidden,
                                              String createKey) {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(communityJid, "communityJid");
        List<BinaryNode> children = new ArrayList<>();
        if (participantBareJids != null) {
            for (String jid : participantBareJids) {
                children.add(BinaryNode.of("participant", Map.of("jid", jid)));
            }
        }
        children.add(BinaryNode.of("linked_parent", Map.of("jid", communityJid)));
        if (hidden) children.add(BinaryNode.of("hidden_group"));
        BinaryNode create = new BinaryNode("create",
            Map.of("subject", subject, "key", createKey), children);
        return iq(iqId, Jid.SERVER_GROUP, create);
    }

    public static BinaryNode linkGroupIq(String iqId, String communityJid,
                                         String childGroupJid, boolean hidden) {
        List<BinaryNode> groupChildren = hidden
            ? List.of(BinaryNode.of("hidden_group")) : null;
        BinaryNode group = new BinaryNode("group",
            Map.of("jid", childGroupJid), groupChildren);
        BinaryNode link = new BinaryNode("link",
            Map.of("link_type", "sub_group"), List.of(group));
        BinaryNode links = new BinaryNode("links", Map.of(), List.of(link));
        return iq(iqId, communityJid, links);
    }

    public static BinaryNode unlinkGroupIq(String iqId, String communityJid,
                                           String childGroupJid) {
        BinaryNode group = BinaryNode.of("group", Map.of("jid", childGroupJid));
        BinaryNode unlink = new BinaryNode("unlink",
            Map.of("unlink_type", "sub_group"), List.of(group));
        return iq(iqId, communityJid, unlink);
    }

    public static BinaryNode subGroupsIq(String iqId, String communityJid) {
        return iq(iqId, communityJid, BinaryNode.of("sub_groups"), "get");
    }

    /** Toggle whether non-admin members may create subgroups in the community. */
    public static BinaryNode allowNonAdminSubGroupCreationIq(
            String iqId, String communityJid, boolean allow) {
        String tag = allow
            ? "allow_non_admin_sub_group_creation"
            : "not_allow_non_admin_sub_group_creation";
        return iq(iqId, communityJid, BinaryNode.of(tag));
    }

    /** Extracts the created group/community JID from a create IQ result. */
    public static String parseCreatedGroupJid(BinaryNode resp) {
        if (resp == null) return null;
        BinaryNode group = resp.child("group");
        if (group == null) return null;
        String jid = group.attr("jid");
        if (jid == null || jid.isBlank()) jid = group.attr("id");
        if (jid == null || jid.isBlank()) return null;
        return jid.contains("@") ? jid : jid + "@" + Jid.SERVER_GROUP;
    }

    public static List<CommunitySubGroup> parseSubGroups(BinaryNode resp) {
        List<CommunitySubGroup> result = new ArrayList<>();
        if (resp == null) return result;
        BinaryNode subGroups = resp.child("sub_groups");
        if (subGroups == null) return result;
        for (BinaryNode child : subGroups.childrenList()) {
            if (!"group".equals(child.tag())) continue;
            CommunitySubGroup sub = parseSubGroup(child);
            if (sub != null) result.add(sub);
        }
        return result;
    }

    public static CommunitySubGroup parseSubGroup(BinaryNode group) {
        if (group == null) return null;
        String jid = group.attr("jid");
        if (jid == null || jid.isBlank()) {
            String id = group.attr("id");
            if (id != null && !id.isBlank()) jid = id + "@" + Jid.SERVER_GROUP;
        }
        if (jid == null || jid.isBlank()) return null;
        long nameSetAt = 0L;
        String st = group.attr("s_t");
        if (st != null) {
            try { nameSetAt = Long.parseLong(st); } catch (NumberFormatException ignored) {}
        }
        return new CommunitySubGroup(
            jid,
            group.attr("subject"),
            nameSetAt,
            group.child("default_sub_group") != null,
            group.child("hidden_group") != null,
            group.child("general_chat") != null);
    }

    /** The announcement group is the community's default subgroup. */
    public static CommunitySubGroup announcementGroup(List<CommunitySubGroup> subGroups) {
        if (subGroups == null) return null;
        for (CommunitySubGroup sub : subGroups) {
            if (sub.defaultSubGroup()) return sub;
        }
        return null;
    }

    private static BinaryNode iq(String iqId, String to, BinaryNode payload) {
        return iq(iqId, to, payload, "set");
    }

    private static BinaryNode iq(String iqId, String to, BinaryNode payload, String type) {
        return new BinaryNode("iq",
            Map.of("id", iqId, "type", type, "xmlns", "w:g2", "to", to),
            List.of(payload));
    }
}
