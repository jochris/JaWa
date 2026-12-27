package id.jawa.feature.business;

import com.google.protobuf.ByteString;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.proto.Wa;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class BusinessAgents {

    public record Agent(String id, String name, Integer deviceId, boolean deleted) {}

    public record Assignment(String chatJid, String agentId, Boolean opened) {}

    private final Map<String, Agent> agents = new ConcurrentHashMap<>();
    private final Map<String, Assignment> assignments = new ConcurrentHashMap<>();
    private final Map<String, Boolean> opened = new ConcurrentHashMap<>();

    public boolean apply(AppStateProcessor.Mutation mutation) {
        if (mutation == null || mutation.action() == null) return false;
        List<String> index = parseIndex(mutation.action().getIndex());
        if (index.size() < 2) return false;
        Wa.SyncActionValue value = mutation.action().getValue();
        boolean remove = mutation.operation()
            == Wa.SyncdMutation.SyncdOperation.REMOVE;
        switch (index.get(0)) {
            case "deviceAgent" -> {
                String id = index.get(1);
                if (remove) {
                    agents.remove(id);
                } else if (value.hasAgentAction()) {
                    var action = value.getAgentAction();
                    agents.put(id, new Agent(id,
                        action.hasName() ? action.getName() : null,
                        action.hasDeviceID() ? action.getDeviceID() : null,
                        action.getIsDeleted()));
                } else {
                    return false;
                }
                return true;
            }
            case "agentChatAssignment" -> {
                String chatJid = index.get(1);
                if (remove || !value.hasChatAssignment()
                        || !value.getChatAssignment().hasDeviceAgentID()
                        || value.getChatAssignment().getDeviceAgentID().isBlank()) {
                    assignments.remove(chatJid);
                } else {
                    assignments.put(chatJid, new Assignment(chatJid,
                        value.getChatAssignment().getDeviceAgentID(),
                        opened.get(chatJid)));
                }
                return true;
            }
            case "agentChatAssignmentOpenedStatus" -> {
                String chatJid = index.get(1);
                if (remove) {
                    opened.remove(chatJid);
                } else if (value.hasChatAssignmentOpenedStatus()) {
                    opened.put(chatJid,
                        value.getChatAssignmentOpenedStatus().getChatOpened());
                } else {
                    return false;
                }
                Assignment current = assignments.get(chatJid);
                if (current != null) {
                    assignments.put(chatJid, new Assignment(chatJid,
                        current.agentId(), opened.get(chatJid)));
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    public int applyAll(List<AppStateProcessor.Mutation> mutations) {
        if (mutations == null) return 0;
        int applied = 0;
        for (AppStateProcessor.Mutation mutation : mutations) {
            if (apply(mutation)) applied++;
        }
        return applied;
    }

    public List<Agent> agents() {
        List<Agent> out = new ArrayList<>(agents.values());
        out.sort(Comparator.comparing(Agent::id));
        return List.copyOf(out);
    }

    public Agent agent(String id) {
        return id == null ? null : agents.get(id);
    }

    public List<Assignment> assignments() {
        List<Assignment> out = new ArrayList<>(assignments.values());
        out.sort(Comparator.comparing(Assignment::chatJid));
        return List.copyOf(out);
    }

    public Assignment assignment(String chatJid) {
        return chatJid == null ? null : assignments.get(chatJid);
    }

    public Agent assignedAgent(String chatJid) {
        Assignment assignment = assignment(chatJid);
        return assignment == null ? null : agents.get(assignment.agentId());
    }

    public List<String> assignedChats(String agentId) {
        if (agentId == null) return List.of();
        return assignments.values().stream()
            .filter(assignment -> agentId.equals(assignment.agentId()))
            .map(Assignment::chatJid)
            .sorted()
            .toList();
    }

    public void clear() {
        agents.clear();
        assignments.clear();
        opened.clear();
    }

    static List<String> parseIndex(ByteString index) {
        if (index == null || index.isEmpty()) return List.of();
        String text = index.toString(StandardCharsets.UTF_8).trim();
        if (!text.startsWith("[") || !text.endsWith("]")) return List.of();
        List<String> out = new ArrayList<>();
        StringBuilder current = null;
        boolean escaped = false;
        for (int i = 1; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if (current == null) {
                if (c == '"') current = new StringBuilder();
                continue;
            }
            if (escaped) {
                current.append(switch (c) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'r' -> '\r';
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    default -> c;
                });
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                out.add(current.toString());
                current = null;
            } else {
                current.append(c);
            }
        }
        return current == null ? List.copyOf(out) : List.of();
    }
}
