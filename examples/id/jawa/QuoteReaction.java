package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageReceiver;

/**
 * Quote-reply and react to incoming messages.
 * Usage: QuoteReaction [session]
 */
public final class QuoteReaction {
    public static void main(String[] args) throws Exception {
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                System.out.println("waiting for messages");
            }
            @Override public void onMessage(MessageReceiver.Decoded decoded) {
                if (decoded.text() == null) return;
                client.messages().sendReply(decoded, "quoted: " + decoded.text());
                client.sendReaction(decoded, "\uD83D\uDD25");
            }
        });
        client.connect();
        client.join();
    }
}
