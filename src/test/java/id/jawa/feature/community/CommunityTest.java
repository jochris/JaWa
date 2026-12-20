package id.jawa.feature.community;

import id.jawa.domain.model.CommunitySubGroup;
import id.jawa.feature.messaging.GroupListQuery;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CommunityTest {

    @Test
    void createCommunityDefaults() {
        BinaryNode iq = CommunityStanzas.createCommunityIq(
            "IQ1", "Astralune", "KEY1", "DESC1",
            CommunityStanzas.CreateOptions.defaults("Komunitas Astralune"));
        assertThat(iq.attr("to")).isEqualTo("g.us");
        assertThat(iq.attr("xmlns")).isEqualTo("w:g2");
        BinaryNode create = iq.child("create");
        assertThat(create.attr("subject")).isEqualTo("Astralune");
        assertThat(create.attr("key")).isEqualTo("KEY1");
        assertThat(create.child("description").attr("id")).isEqualTo("DESC1");
        assertThat(create.child("description").child("body").textContent())
            .isEqualTo("Komunitas Astralune");
        assertThat(create.child("parent").attr("default_membership_approval_mode"))
            .isEqualTo("request_required");
        assertThat(create.child("allow_non_admin_sub_group_creation")).isNotNull();
        assertThat(create.child("create_general_chat")).isNotNull();
    }

    @Test
    void createCommunityRestrictedOptions() {
        BinaryNode iq = CommunityStanzas.createCommunityIq(
            "IQ1", "Astralune", "KEY1", null,
            new CommunityStanzas.CreateOptions(null, false, false, false));
        BinaryNode create = iq.child("create");
        assertThat(create.child("description")).isNull();
        assertThat(create.child("parent").attrs()).isEmpty();
        assertThat(create.child("allow_non_admin_sub_group_creation")).isNull();
        assertThat(create.child("create_general_chat")).isNull();
    }

    @Test
    void createHiddenSubGroup() {
        BinaryNode iq = CommunityStanzas.createSubGroupIq(
            "IQ2", "Moderator", List.of("62812@s.whatsapp.net"),
            "111@g.us", true, "KEY2");
        BinaryNode create = iq.child("create");
        assertThat(create.children("participant")).hasSize(1);
        assertThat(create.child("linked_parent").attr("jid")).isEqualTo("111@g.us");
        assertThat(create.child("hidden_group")).isNotNull();

        BinaryNode visible = CommunityStanzas.createSubGroupIq(
            "IQ3", "Umum", List.of(), "111@g.us", false, "KEY3");
        assertThat(visible.child("create").child("hidden_group")).isNull();
    }

    @Test
    void linkHiddenAndVisibleGroup() {
        BinaryNode hidden = CommunityStanzas.linkGroupIq(
            "IQ4", "111@g.us", "222@g.us", true);
        BinaryNode group = hidden.child("links").child("link").child("group");
        assertThat(hidden.attr("to")).isEqualTo("111@g.us");
        assertThat(hidden.child("links").child("link").attr("link_type"))
            .isEqualTo("sub_group");
        assertThat(group.attr("jid")).isEqualTo("222@g.us");
        assertThat(group.child("hidden_group")).isNotNull();

        BinaryNode visible = CommunityStanzas.linkGroupIq(
            "IQ5", "111@g.us", "222@g.us", false);
        assertThat(visible.child("links").child("link").child("group")
            .child("hidden_group")).isNull();

        BinaryNode unlink = CommunityStanzas.unlinkGroupIq("IQ6", "111@g.us", "222@g.us");
        assertThat(unlink.child("unlink").attr("unlink_type")).isEqualTo("sub_group");
    }

    @Test
    void membershipSettingsStanzas() {
        BinaryNode allow = CommunityStanzas.allowNonAdminSubGroupCreationIq(
            "IQ7", "111@g.us", true);
        assertThat(allow.child("allow_non_admin_sub_group_creation")).isNotNull();
        BinaryNode deny = CommunityStanzas.allowNonAdminSubGroupCreationIq(
            "IQ8", "111@g.us", false);
        assertThat(deny.child("not_allow_non_admin_sub_group_creation")).isNotNull();
    }

    @Test
    void parseCreatedAndSubGroups() {
        BinaryNode created = new BinaryNode("iq", Map.of("type", "result"),
            List.of(new BinaryNode("group", Map.of("id", "111"), null)));
        assertThat(CommunityStanzas.parseCreatedGroupJid(created)).isEqualTo("111@g.us");
        assertThat(CommunityStanzas.parseCreatedGroupJid(
            new BinaryNode("iq", Map.of(), null))).isNull();

        BinaryNode resp = new BinaryNode("iq", Map.of("type", "result"), List.of(
            new BinaryNode("sub_groups", Map.of(), List.of(
                new BinaryNode("group",
                    Map.of("jid", "222@g.us", "subject", "Pengumuman", "s_t", "1700000000"),
                    List.of(BinaryNode.of("default_sub_group"))),
                new BinaryNode("group",
                    Map.of("id", "333", "subject", "Moderator"),
                    List.of(BinaryNode.of("hidden_group"))),
                new BinaryNode("group",
                    Map.of("jid", "444@g.us", "subject", "Umum"),
                    List.of(BinaryNode.of("general_chat")))))));
        List<CommunitySubGroup> subs = CommunityStanzas.parseSubGroups(resp);
        assertThat(subs).hasSize(3);
        assertThat(subs.get(0).defaultSubGroup()).isTrue();
        assertThat(subs.get(0).nameSetAt()).isEqualTo(1700000000L);
        assertThat(subs.get(1).jid()).isEqualTo("333@g.us");
        assertThat(subs.get(1).hidden()).isTrue();
        assertThat(subs.get(2).generalChat()).isTrue();
        assertThat(CommunityStanzas.announcementGroup(subs).jid()).isEqualTo("222@g.us");
        assertThat(CommunityStanzas.announcementGroup(List.of())).isNull();
    }

    @Test
    void groupInfoCommunityClassification() {
        BinaryNode parent = new BinaryNode("group",
            Map.of("id", "111", "subject", "Astralune", "creator", "62812@s.whatsapp.net"),
            List.of(
                BinaryNode.of("parent",
                    Map.of("default_membership_approval_mode", "request_required")),
                BinaryNode.of("allow_non_admin_sub_group_creation"),
                BinaryNode.of("membership_approval_mode"),
                new BinaryNode("member_add_mode", Map.of(), "admin_add"),
                BinaryNode.of("announcement"),
                BinaryNode.of("locked")));
        GroupListQuery.GroupInfo info = GroupListQuery.parseSingleGroup(parent);
        assertThat(info.isCommunity()).isTrue();
        assertThat(info.defaultMembershipApprovalMode()).isEqualTo("request_required");
        assertThat(info.allowNonAdminSubGroupCreation()).isTrue();
        assertThat(info.membershipApprovalMode()).isTrue();
        assertThat(info.memberAddMode()).isEqualTo("admin_add");
        assertThat(info.announce()).isTrue();
        assertThat(info.locked()).isTrue();

        BinaryNode announce = new BinaryNode("group",
            Map.of("id", "222", "subject", "Pengumuman"),
            List.of(
                BinaryNode.of("linked_parent", Map.of("jid", "111@g.us")),
                BinaryNode.of("default_sub_group")));
        GroupListQuery.GroupInfo sub = GroupListQuery.parseSingleGroup(announce);
        assertThat(sub.isCommunity()).isFalse();
        assertThat(sub.linkedParentJid()).isEqualTo("111@g.us");
        assertThat(sub.isCommunityAnnounce()).isTrue();

        BinaryNode hidden = new BinaryNode("group",
            Map.of("id", "333", "subject", "Moderator"),
            List.of(
                BinaryNode.of("linked_parent", Map.of("jid", "111@g.us")),
                BinaryNode.of("hidden_group")));
        assertThat(GroupListQuery.parseSingleGroup(hidden).hiddenGroup()).isTrue();
    }
}
