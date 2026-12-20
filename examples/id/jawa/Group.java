package id.jawa;

import id.jawa.client.JaWaClient;

import java.util.List;

/**
 * List joined groups, send to one, and invoke Meta AI inline.
 * Usage: Group [session] [groupJid]
 */
public final class Group {
    public static void main(String[] args) throws Exception {
        String group = ExampleSupport.arg(args, 1, null);
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                client.queryJoinedGroups().whenComplete((groups, err) -> {
                    if (err != null) { System.err.println(err); return; }
                    groups.forEach(g -> System.out.println(
                        g.jid() + " " + g.subject() + " ("
                            + g.participantJids().size() + ")"));
                });
                if (group != null) {
                    client.sendGroupText(group, "Hello group from JaWa");
                    client.messages().invokeBotInGroup(group,
                        id.jawa.feature.bot.BotMessages.META_AI_JID,
                        id.jawa.feature.bot.BotMessages.META_AI_PERSONA,
                        "jelaskan JaWa singkat");
                }
            }
        });
        client.connect();
        client.join();
    }
}
