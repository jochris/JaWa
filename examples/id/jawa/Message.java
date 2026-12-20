package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.feature.bot.RichMessage;

import java.util.List;

/**
 * Send text, a poll, a location, and an AI rich response once connected.
 * Usage: Message [session] <chatJid>
 */
public final class Message {
    public static void main(String[] args) throws Exception {
        String chat = ExampleSupport.arg(args, 1, null);
        if (chat == null) throw new IllegalArgumentException("chatJid required");
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                client.messages().sendText(chat, "Hello from JaWa");
                client.messages().sendPoll(chat, "Pick one",
                    List.of("Java", "Go"), 1);
                client.sendLocation(chat, -2.9761, 104.7754,
                    "Palembang", "South Sumatra");
                client.messages().sendRichResponse(chat, List.of(
                    RichMessage.Submessage.text("Rich **hello**"),
                    RichMessage.Submessage.code("java",
                        "System.out.println(\"JaWa\");"),
                    RichMessage.Submessage.table("Plan",
                        List.of(List.of("Name", "Limit"),
                            List.of("Basic", "5000")), true)));
                client.messages().sendMetaAiPrompt("Halo, siapa kamu?");
            }
        });
        client.connect();
        client.join();
    }
}
