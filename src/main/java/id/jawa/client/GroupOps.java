package id.jawa.client;

import id.jawa.domain.model.CommunitySubGroup;
import id.jawa.domain.model.DeviceInfo;
import id.jawa.domain.model.GroupJoinRequest;
import id.jawa.domain.model.Jid;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.bot.ReportingToken;
import id.jawa.feature.messaging.GroupAction;
import id.jawa.feature.messaging.GroupListQuery;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.community.CommunityStanzas;
import id.jawa.feature.status.StatusMessages;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

final class GroupOps {

    private final JaWaClient c;

    GroupOps(JaWaClient c) {
        this.c = c;
    }

    /**
     * Invokes a bot inline in a group: the group sees the mention message
     * and the bot receives an encrypted sidecar copy.
     */
    public CompletableFuture<String> invokeBotInGroup(
            String groupJid, String botJid, String personaId, String text) {
        String mention = "@" + BotMessages.bare(botJid).split("@")[0] + " ";
        String promptText = text != null && text.startsWith(mention.strip())
            ? text : mention + (text == null ? "" : text);
        BotMessages.InlinePrompt prompt = BotMessages.inlinePrompt(
            promptText, botJid, personaId, Bytes.random(32));
        return c.identityOps.queryDevices(List.of(botJid)).thenCompose(devicesMap -> {
            List<String> botDevices = new ArrayList<>();
            Jid base = Jid.parse(botJid);
            for (DeviceInfo device : devicesMap.getOrDefault(botJid, List.of())) {
                botDevices.add(device.asJid(base.user(), base.server()).asString());
            }
            if (botDevices.isEmpty()) botDevices.add(botJid);
            return c.identityOps.fetchBundlesAndInstallSessions(botDevices)
                .thenCompose(addresses -> {
                    BinaryNode sidecar = c.interactiveOps.buildBotSidecar(botJid, botDevices,
                        prompt.sidecarMessage());
                    return sendGroupMessage(groupJid, prompt.groupMessage(),
                        sidecar == null ? List.of() : List.of(sidecar));
                });
        });
    }

    /** Posts a Status inside a group using groupStatusMessageV2 plus meta. */
    public CompletableFuture<String> sendGroupStatus(
            String groupJid, Wa.Message message) {
        if (groupJid == null || !groupJid.endsWith("@g.us")) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("group status target must be a group JID"));
        }
        Objects.requireNonNull(message, "message");
        return sendGroupMessage(groupJid,
            StatusMessages.groupStatusMessage(message),
            List.of(StatusMessages.groupStatusMetaNode()), Map.of());
    }

    public CompletableFuture<String> sendGroupStatusText(
            String groupJid, String text, int backgroundArgb, int fontType) {
        return sendGroupStatus(groupJid,
            MessageEncoder.statusTextMessage(text, backgroundArgb, fontType));
    }

    /** Deletes a group Status; edit=7 for own, edit=8 for admin delete. */
    public CompletableFuture<String> deleteGroupStatus(
            String groupJid, String statusMsgId, String authorJid,
            boolean fromMe) {
        if (groupJid == null || !groupJid.endsWith("@g.us")) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("group status target must be a group JID"));
        }
        Wa.Message revoke = StatusMessages.revokeMessage(
            groupJid, statusMsgId, authorJid, fromMe);
        return sendGroupMessage(groupJid, revoke,
            List.of(StatusMessages.groupStatusMetaNode()),
            Map.of("edit", fromMe ? "7" : "8"));
    }

    public CompletableFuture<BinaryNode> updateGroupPicture(
            String groupJid, byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) {
            return removeGroupPicture(groupJid);
        }
        String iqId = c.connectionOps.newIqId();
        BinaryNode picNode = new BinaryNode("picture",
            Map.of("type", "image"),
            imageBytes);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:profile:picture", "id", iqId),
            List.of(picNode));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> removeGroupPicture(String groupJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode picNode = new BinaryNode("picture",
            Map.of("type", "delete"),
            null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:profile:picture", "id", iqId),
            List.of(picNode));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<String>
            sendGroupText(String groupJid, String text) {
        return sendGroupMessage(groupJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String>
            sendGroupMessage(String groupJid, Wa.Message msg) {
        return sendGroupMessage(groupJid, msg, List.of());
    }

    CompletableFuture<String> sendGroupMessage(
            String groupJid, Wa.Message msg, List<BinaryNode> extraNodes) {
        return sendGroupMessage(groupJid, msg, extraNodes, Map.of());
    }

    CompletableFuture<String> sendGroupMessage(
            String groupJid, Wa.Message msg, List<BinaryNode> extraNodes,
            Map<String, String> extraAttrs) {
        final Wa.Message outboundMsg = c.outboundOps.prepareOutbound(groupJid,
            c.profileOps.wrapEphemeralIfNeeded(groupJid, msg));
        GroupListQuery.GroupInfo cached = c.groupCache.get(groupJid);
        CompletableFuture<GroupListQuery.GroupInfo> targetFuture =
            cached != null
                ? CompletableFuture.completedFuture(cached)
                : queryGroupInfo(groupJid);

        return targetFuture.thenCompose(target -> {
            if (target == null) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("not a member of group: " + groupJid));
            }
            LinkedHashSet<String> bareUsers = new LinkedHashSet<>();
            for (String pj : target.participantJids()) {
                Jid j = Jid.parse(pj);
                if (j == null) continue;
                bareUsers.add(j.user() + "@" + j.server());
            }
            if (bareUsers.isEmpty()) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("group has no participants"));
            }
            return c.identityOps.queryDevices(bareUsers).thenCompose(devicesMap -> {
                List<String> allDeviceJids = new ArrayList<>();
                for (var entry : devicesMap.entrySet()) {
                    Jid base = Jid.parse(entry.getKey());
                    if (base == null) continue;
                    for (var d : entry.getValue()) {
                        allDeviceJids.add(d.asJid(base.user(), base.server()).asString());
                    }
                }
                return c.identityOps.fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                    String msgId = c.connectionOps.generateMessageId();
                    c.messageSendLock.lock();
                    try {
                        List<BinaryNode> extras = new ArrayList<>(extraNodes);
                        if (c.sendReportingTokens
                                && ReportingToken.eligible(outboundMsg)) {
                            BinaryNode reporting = ReportingToken.node(
                                outboundMsg, msgId,
                                c.messageOps.reportingSenderJid(groupJid), groupJid);
                            if (reporting != null) extras.add(reporting);
                        }
                        GroupSender.Result result =
                            GroupSender.buildStanza(
                                c.protocolStore, c.senderKeyStore, c.creds, msgId,
                                groupJid, allDeviceJids, outboundMsg, extras,
                                extraAttrs);
                        if (result.phash() != null && !result.phash().isEmpty()) {
                            c.groupPhashMap.put(groupJid, result.phash());
                        }
                        c.messageOps.send(result.stanza());
                        c.sentMessageCache.put(groupJid, msgId, outboundMsg);
                        if (!result.failedSkdmRecipients().isEmpty()) {
                            JaWaClient.LOG.warn("Group message {} SKDM could not be encrypted for "
                                    + "{} device(s) {}; they can recover via retry receipt",
                                msgId, result.failedSkdmRecipients().size(),
                                result.failedSkdmRecipients());
                        }
                        c.messageSecrets.captureOwn(groupJid, c.identityOps.ownJids(), msgId,
                            outboundMsg, System.currentTimeMillis() / 1000L);
                        JaWaClient.LOG.info("Sent group message id={} to={} ({} participant device(s), SKDM to {}, phash={})",
                            msgId, groupJid, allDeviceJids.size(), result.skdmRecipients(), result.phash());
                        return msgId;
                    } finally {
                        c.messageSendLock.unlock();
                    }
                });
            });
        });
    }

    static List<String> normalizeCreateParticipants(
            List<String> participantBareJids, List<String> ownJids) {
        LinkedHashSet<String> own = new LinkedHashSet<>();
        for (String ownJid : ownJids) {
            Jid parsed = Jid.parse(ownJid);
            if (parsed != null) own.add(parsed.user() + "@" + parsed.server());
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String participant : participantBareJids) {
            Jid parsed = Jid.parse(participant);
            if (parsed == null) continue;
            String bare = parsed.user() + "@" + parsed.server();
            if (!own.contains(bare)) normalized.add(bare);
        }
        return List.copyOf(normalized);
    }

    public CompletableFuture<String> createGroup(
            String name, List<String> participantBareJids) {
        participantBareJids = normalizeCreateParticipants(
            participantBareJids, c.identityOps.ownJids());
        String iqId = c.connectionOps.newIqId();
        String createKey = c.connectionOps.newIqId().toUpperCase();
        BinaryNode iq = GroupAction.buildCreate(
            iqId, name, participantBareJids, createKey);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createGroup rejected: " + resp);
            }
            BinaryNode group = resp.child("group");
            if (group == null) throw new IllegalStateException("createGroup response missing <group>: " + resp);
            String jid = group.attr("id");
            if (jid != null && !jid.contains("@")) jid = jid + "@" + Jid.SERVER_GROUP;
            return jid;
        });
    }

    /**
     * Creates a WhatsApp Community (parent group). The server creates the
     * linked announcement subgroup automatically; fetch it with
     * {@link #getAnnouncementGroup(String)}.
     *
     * @return CompletableFuture resolving to the community JID
     */
    public CompletableFuture<String> createCommunity(String subject, String description) {
        return createCommunity(subject, CommunityStanzas.CreateOptions.defaults(description));
    }

    public CompletableFuture<String> createCommunity(
            String subject, CommunityStanzas.CreateOptions options) {
        String createKey = c.connectionOps.newIqId().toUpperCase();
        BinaryNode iq = CommunityStanzas.createCommunityIq(
            c.connectionOps.newIqId(), subject, createKey, c.connectionOps.newIqId().toUpperCase(), options);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createCommunity rejected: " + resp);
            }
            String jid = CommunityStanzas.parseCreatedGroupJid(resp);
            if (jid == null) {
                throw new IllegalStateException(
                    "createCommunity response missing <group>: " + resp);
            }
            return jid;
        });
    }

    /**
     * Creates a subgroup already linked to a community. A hidden subgroup is
     * not listed to community members who are not in it; visibility is fixed
     * at creation and can only change by unlinking and re-linking.
     *
     * @return CompletableFuture resolving to the subgroup JID
     */
    public CompletableFuture<String> createCommunityGroup(
            String subject, List<String> participantBareJids,
            String communityJid, boolean hidden) {
        BinaryNode iq = CommunityStanzas.createSubGroupIq(
            c.connectionOps.newIqId(), subject, participantBareJids, communityJid, hidden,
            c.connectionOps.newIqId().toUpperCase());
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createCommunityGroup rejected: " + resp);
            }
            String jid = CommunityStanzas.parseCreatedGroupJid(resp);
            if (jid == null) {
                throw new IllegalStateException(
                    "createCommunityGroup response missing <group>: " + resp);
            }
            return jid;
        });
    }

    public CompletableFuture<String> createCommunityGroup(
            String subject, List<String> participantBareJids, String communityJid) {
        return createCommunityGroup(subject, participantBareJids, communityJid, false);
    }

    public CompletableFuture<Void> leaveGroup(String groupJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildLeave(iqId, groupJid);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("leaveGroup rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> updateGroupParticipants(
            String groupJid,
            GroupAction.ParticipantChange action,
            List<String> participantBareJids) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildParticipantChange(
            iqId, groupJid, action, participantBareJids);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(action + " rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupSubject(String groupJid, String name) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildSetSubject(iqId, groupJid, name);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupSubject rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupDescription(
            String groupJid, String body, String previousId) {
        String iqId = c.connectionOps.newIqId();
        String newId = c.connectionOps.newIqId().toUpperCase();
        BinaryNode iq = GroupAction.buildSetDescription(
            iqId, groupJid, body, previousId, newId);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupDescription rejected: " + resp);
            }
        });
    }

    public CompletableFuture<String> getGroupInviteLink(String groupJid, boolean reset) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildInviteLink(iqId, groupJid, reset);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("getGroupInviteLink rejected: " + resp);
            }
            BinaryNode invite = resp.child("invite");
            if (invite == null || invite.attr("code") == null) {
                throw new IllegalStateException("No invite code found in response: " + resp);
            }
            return "https://chat.whatsapp.com/" + invite.attr("code");
        });
    }

    public CompletableFuture<String> getGroupInviteLink(String groupJid) {
        return getGroupInviteLink(groupJid, false);
    }

    public CompletableFuture<String> revokeGroupInviteLink(String groupJid) {
        return getGroupInviteLink(groupJid, true);
    }

    public CompletableFuture<BinaryNode> getGroupInfoFromLink(String code) {
        String cleanCode = OutboundOps.cleanInviteCode(code);
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildLinkInfo(iqId, cleanCode);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("getGroupInfoFromLink rejected: " + resp);
            }
            return resp.child("group");
        });
    }

    public CompletableFuture<String> joinGroupWithLink(String code) {
        String cleanCode = OutboundOps.cleanInviteCode(code);
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildJoinWithLink(iqId, cleanCode);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("joinGroupWithLink rejected: " + resp);
            }
            BinaryNode req = resp.child("membership_approval_request");
            if (req != null && req.attr("jid") != null) {
                return req.attr("jid");
            }
            BinaryNode group = resp.child("group");
            if (group != null && group.attr("jid") != null) {
                return group.attr("jid");
            }
            throw new IllegalStateException("Neither group nor approval request returned in response: " + resp);
        });
    }

    public CompletableFuture<Void> setGroupLocked(String groupJid, boolean locked) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildSetLocked(iqId, groupJid, locked);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupLocked rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupAnnounce(String groupJid, boolean announce) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupAction.buildSetAnnounce(iqId, groupJid, announce);
        return c.connectionOps.sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupAnnounce rejected: " + resp);
            }
        });
    }

    public CompletableFuture<List<GroupListQuery.GroupInfo>>
            queryJoinedGroups() {
        return queryJoinedGroups(false);
    }

    public CompletableFuture<List<GroupListQuery.GroupInfo>>
            queryJoinedGroups(boolean forceRefresh) {
        if (!forceRefresh && !c.groupCache.isEmpty()) {
            return CompletableFuture.completedFuture(
                new ArrayList<>(c.groupCache.values()));
        }
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupListQuery.buildQuery(iqId);
        JaWaClient.LOG.debug("Sent joined-groups query id={}", iqId);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                JaWaClient.LOG.warn("Group list query rejected: {}", resp);
                return List.of();
            }
            var list = GroupListQuery.parseResponse(resp);
            for (var g : list) {
                c.groupCache.put(g.jid(), g);
                if (g.isEphemeral() && g.ephemeralExpiration() > 0) {
                    c.chatEphemeralTimers.put(g.jid(), g.ephemeralExpiration());
                } else {
                    c.chatEphemeralTimers.remove(g.jid());
                }
            }
            return list;
        });
    }

    public CompletableFuture<GroupListQuery.GroupInfo>
            queryGroupInfo(String groupJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = GroupListQuery.buildGroupInfoQuery(iqId, groupJid);
        JaWaClient.LOG.debug("Sent group info query id={} to={}", iqId, groupJid);
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                JaWaClient.LOG.warn("Group info query rejected for {}: {}", groupJid, resp);
                return null;
            }
            BinaryNode groupNode = resp.child("group");
            if (groupNode == null) return null;
            GroupListQuery.GroupInfo info =
                GroupListQuery.parseSingleGroup(groupNode);
            if (info != null) {
                c.groupCache.put(info.jid(), info);
                if (info.isEphemeral() && info.ephemeralExpiration() > 0) {
                    c.chatEphemeralTimers.put(info.jid(), info.ephemeralExpiration());
                }
            }
            return info;
        });
    }

    public CompletableFuture<Void> setGroupJoinApprovalMode(String groupJid, boolean approvalRequired) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode groupJoin = new BinaryNode("group_join", Map.of("state", approvalRequired ? "on" : "off"), null);
        BinaryNode approvalNode = new BinaryNode("membership_approval_mode", Map.of(), List.of(groupJoin));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(approvalNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<Void> setGroupMemberAddMode(String groupJid, boolean adminOnly) {
        String iqId = c.connectionOps.newIqId();
        String modeStr = adminOnly ? "admin_add" : "all_member_add";
        BinaryNode modeNode = new BinaryNode("member_add_mode", Map.of(), modeStr.getBytes(StandardCharsets.UTF_8));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(modeNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<List<GroupJoinRequest>> getGroupRequestParticipants(String groupJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode reqNode = new BinaryNode("membership_approval_requests", Map.of(), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(reqNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode reqs = resp.child("membership_approval_requests");
            List<GroupJoinRequest> list = new ArrayList<>();
            if (reqs != null) {
                for (BinaryNode item : reqs.children("membership_approval_request")) {
                    String jid = item.attr("jid");
                    long time = 0L;
                    try {
                        String tStr = item.attr("request_time");
                        if (tStr != null && !tStr.isEmpty()) {
                            time = Long.parseLong(tStr);
                        }
                    } catch (Exception ignored) {}
                    if (jid != null) {
                        list.add(new GroupJoinRequest(jid, time));
                    }
                }
            }
            return list;
        });
    }

    public CompletableFuture<Void> updateGroupRequestParticipants(
            String groupJid, List<String> userJids, boolean approve) {
        String iqId = c.connectionOps.newIqId();
        String action = approve ? "approve" : "reject";
        List<BinaryNode> participants = new ArrayList<>();
        for (String jid : userJids) {
            participants.add(new BinaryNode("participant", Map.of("jid", jid), null));
        }
        BinaryNode actionNode = new BinaryNode(action, Map.of(), participants);
        BinaryNode reqAction = new BinaryNode("membership_requests_action", Map.of(), List.of(actionNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(reqAction));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<List<CommunitySubGroup>> getSubGroups(String communityJid) {
        return c.connectionOps.sendIqAsync(CommunityStanzas.subGroupsIq(c.connectionOps.newIqId(), communityJid))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("getSubGroups rejected: " + resp);
                }
                return CommunityStanzas.parseSubGroups(resp);
            });
    }

    /** Fetches the community announcement group (its default subgroup), or null. */
    public CompletableFuture<CommunitySubGroup> getAnnouncementGroup(String communityJid) {
        return getSubGroups(communityJid)
            .thenApply(CommunityStanzas::announcementGroup);
    }

    public CompletableFuture<List<String>> getLinkedGroupsParticipants(String communityJid) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", communityJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(new BinaryNode("linked_groups_participants", Map.of(), null)));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> {
            BinaryNode node = resp.child("linked_groups_participants");
            if (node == null) return List.of();
            List<String> list = new ArrayList<>();
            for (BinaryNode child : node.childrenList()) {
                if ("participant".equals(child.tag()) && child.attr("jid") != null) {
                    list.add(child.attr("jid"));
                }
            }
            return list;
        });
    }

    public CompletableFuture<Void> linkGroup(String communityJid, String childGroupJid) {
        return linkGroup(communityJid, childGroupJid, false);
    }

    /**
     * Links an existing group under a community. Hidden groups are not listed
     * to community members who are not in them; visibility is fixed at link
     * time and can only change by unlinking and re-linking.
     */
    public CompletableFuture<Void> linkGroup(
            String communityJid, String childGroupJid, boolean hidden) {
        return c.connectionOps.sendIqAsync(CommunityStanzas.linkGroupIq(
                c.connectionOps.newIqId(), communityJid, childGroupJid, hidden))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("linkGroup rejected: " + resp);
                }
            });
    }

    public CompletableFuture<Void> unlinkGroup(String communityJid, String childGroupJid) {
        return c.connectionOps.sendIqAsync(CommunityStanzas.unlinkGroupIq(
                c.connectionOps.newIqId(), communityJid, childGroupJid))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("unlinkGroup rejected: " + resp);
                }
            });
    }

    /** Membership setting: whether non-admin members may create subgroups. */
    public CompletableFuture<Void> setCommunityAllowNonAdminSubGroupCreation(
            String communityJid, boolean allow) {
        return c.connectionOps.sendIqAsync(CommunityStanzas.allowNonAdminSubGroupCreationIq(
                c.connectionOps.newIqId(), communityJid, allow))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "setCommunityAllowNonAdminSubGroupCreation rejected: " + resp);
                }
            });
    }

    /** Membership setting: admin approval required to join the community. */
    public CompletableFuture<Void> setCommunityJoinApprovalMode(
            String communityJid, boolean approvalRequired) {
        return setGroupJoinApprovalMode(communityJid, approvalRequired);
    }

    /** Membership setting: only admins may add members to the community. */
    public CompletableFuture<Void> setCommunityMemberAddMode(
            String communityJid, boolean adminOnly) {
        return setGroupMemberAddMode(communityJid, adminOnly);
    }

    /** Pending community join requests awaiting admin approval. */
    public CompletableFuture<List<GroupJoinRequest>> getCommunityRequestParticipants(
            String communityJid) {
        return getGroupRequestParticipants(communityJid);
    }

    /** Approves or rejects pending community join requests. */
    public CompletableFuture<Void> updateCommunityRequestParticipants(
            String communityJid, List<String> userJids, boolean approve) {
        return updateGroupRequestParticipants(communityJid, userJids, approve);
    }

    public CompletableFuture<BinaryNode> getGroupInfoFromInvite(String groupJid, String inviterJid, String code, long expiration) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode addReq = new BinaryNode("add_request", Map.of("code", code, "expiration", String.valueOf(expiration), "admin", inviterJid), null);
        BinaryNode query = new BinaryNode("query", Map.of(), List.of(addReq));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(query));
        return c.connectionOps.sendIqAsync(iq);
    }

    public CompletableFuture<Void> joinGroupWithInvite(String groupJid, String inviterJid, String code, long expiration) {
        String iqId = c.connectionOps.newIqId();
        BinaryNode acceptNode = new BinaryNode("accept", Map.of("code", code, "expiration", String.valueOf(expiration), "admin", inviterJid), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(acceptNode));
        return c.connectionOps.sendIqAsync(iq).thenApply(resp -> null);
    }
}
