package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageEncoder;

import java.util.List;

/**
 * Buttons, CTA, and list messages.
 * Usage: Interactive [session] <chatJid>
 */
public final class Interactive {
    public static void main(String[] args) throws Exception {
        String chat = ExampleSupport.arg(args, 1, null);
        if (chat == null) throw new IllegalArgumentException("chatJid required");
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                client.sendButtonsMessage(chat, "Choose", "JaWa", List.of(
                    new MessageEncoder.QuickReplyButton("yes", "Yes"),
                    new MessageEncoder.QuickReplyButton("no", "No")));
                client.sendCtaButtons(chat, "Links", "JaWa", List.of(
                    MessageEncoder.CtaButton.url("GitHub",
                        "https://github.com/jochris/JaWa"),
                    MessageEncoder.CtaButton.copy("Copy code", "JAWA")));
                client.sendListMessage(chat, "Menu", "Pick a command", "JaWa",
                    "Open", List.of(new MessageEncoder.ListSection("Main",
                        List.of(new MessageEncoder.ListRow("ping", "Ping", null),
                            new MessageEncoder.ListRow("info", "Info", null)))));
            }
            @Override public void onMessage(
                    id.jawa.feature.messaging.MessageReceiver.Decoded decoded) {
                if (decoded.interactive() != null) {
                    System.out.println("selected: "
                        + decoded.interactive().selectedId());
                }
            }
        });
        client.connect();
        client.join();
    }
}
