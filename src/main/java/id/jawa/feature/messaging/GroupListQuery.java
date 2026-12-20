package id.jawa.feature.messaging;

import id.jawa.domain.model.Jid;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class GroupListQuery {

    private GroupListQuery() {}

    public record GroupInfo(
        String jid,
        String subject,
        long creationTimestamp,
        long subjectTimestamp,
        String owner,
        List<String> participantJids,
        boolean isEphemeral,
        int ephemeralExpiration,
        boolean isCommunity,
        String linkedParentJid,
        boolean defaultSubGroup,
        boolean generalChat,
        boolean hiddenGroup,
        String defaultMembershipApprovalMode,
        boolean allowNonAdminSubGroupCreation,
        boolean membershipApprovalMode,
        String memberAddMode,
        boolean announce,
        boolean locked
    ) {
        public GroupInfo(String jid, String subject, long creationTimestamp, long subjectTimestamp, String owner, List<String> participantJids) {
            this(jid, subject, creationTimestamp, subjectTimestamp, owner, participantJids, false, 0);
        }

        public GroupInfo(String jid, String subject, long creationTimestamp, long subjectTimestamp,
                         String owner, List<String> participantJids,
                         boolean isEphemeral, int ephemeralExpiration) {
            this(jid, subject, creationTimestamp, subjectTimestamp, owner, participantJids,
                isEphemeral, ephemeralExpiration, false, null, false, false, false,
                null, false, false, null, false, false);
        }

        /** True for the community announcement (default) subgroup. */
        public boolean isCommunityAnnounce() { return defaultSubGroup; }
    }

    public static BinaryNode buildQuery(String iqId) {
        BinaryNode participating = new BinaryNode("participating", Map.of(),
            List.of(
                new BinaryNode("participants", Map.of(), null),
                new BinaryNode("description",  Map.of(), null)
            ));
        return new BinaryNode("iq",
            Map.of(
                "to",    Jid.SERVER_GROUP,
                "xmlns", "w:g2",
                "type",  "get",
                "id",    iqId
            ),
            List.of(participating));
    }

    public static BinaryNode buildGroupInfoQuery(String iqId, String groupJid) {
        BinaryNode query = new BinaryNode("query", Map.of("request", "interactive"), null);
        return new BinaryNode("iq",
            Map.of(
                "to",    groupJid,
                "xmlns", "w:g2",
                "type",  "get",
                "id",    iqId
            ),
            List.of(query));
    }

    public static GroupInfo parseSingleGroup(BinaryNode g) {
        if (g == null) return null;
        String groupId = g.attr("id");
        String creator = g.attr("creator");
        String subject = g.attr("subject", "");
        long creation = parseLong(g.attr("creation"), 0);
        long subjectTs = parseLong(g.attr("s_t"), 0);
        String groupJid = g.attr("jid");
        if (groupJid == null || groupJid.isEmpty()) {
            groupJid = (groupId != null ? groupId : "") + "@" + Jid.SERVER_GROUP;
        }
        List<String> participants = new ArrayList<>();
        for (BinaryNode p : g.childrenList()) {
            if (!"participant".equals(p.tag())) continue;
            String pj = p.attr("jid");
            if (pj != null) participants.add(pj);
        }
        boolean isEphemeral = false;
        int ephemeralExpiration = 0;
        BinaryNode ephNode = g.child("ephemeral");
        if (ephNode != null) {
            isEphemeral = true;
            ephemeralExpiration = (int) parseLong(ephNode.attr("expiration"), 0);
        }
        BinaryNode parent = g.child("parent");
        BinaryNode linkedParent = g.child("linked_parent");
        BinaryNode memberAdd = g.child("member_add_mode");
        return new GroupInfo(groupJid, subject, creation, subjectTs, creator, participants,
            isEphemeral, ephemeralExpiration,
            parent != null,
            linkedParent == null ? null : linkedParent.attr("jid"),
            g.child("default_sub_group") != null,
            g.child("general_chat") != null,
            g.child("hidden_group") != null,
            parent == null ? null : parent.attr("default_membership_approval_mode"),
            g.child("allow_non_admin_sub_group_creation") != null,
            g.child("membership_approval_mode") != null,
            memberAdd == null ? null : memberAdd.textContent(),
            g.child("announcement") != null,
            g.child("locked") != null);
    }

    public static List<GroupInfo> parseResponse(BinaryNode iqResponse) {
        List<GroupInfo> out = new ArrayList<>();
        BinaryNode groups = iqResponse.child("groups");
        if (groups == null) {
            BinaryNode single = iqResponse.child("group");
            if (single != null) {
                GroupInfo info = parseSingleGroup(single);
                if (info != null) out.add(info);
            }
            return out;
        }
        for (BinaryNode g : groups.childrenList()) {
            if (!"group".equals(g.tag())) continue;
            GroupInfo info = parseSingleGroup(g);
            if (info != null) out.add(info);
        }
        return out;
    }

    private static long parseLong(String s, long fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return fallback; }
    }
}
