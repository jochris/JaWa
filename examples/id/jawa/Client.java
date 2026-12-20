package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageReceiver;

/**
 * Long-lived client: receive messages and answer "ping" with "pong".
 * Usage: Client [session] [phone]
 */
public final class Client {
    public static void main(String[] args) throws Exception {
        JaWaClient client = ExampleSupport.client(args);
        JaWaClient.Listener pairing = ExampleSupport.pairingListener(
            client, ExampleSupport.arg(args, 1, null));
        client.listener(new JaWaClient.Listener() {
            @Override public void onQr(java.util.List<String> qrs) { pairing.onQr(qrs); }
            @Override public void onConnected() { System.out.println("connected"); }
            @Override public void onMessage(MessageReceiver.Decoded decoded) {
                System.out.println(decoded.chatJid() + ": " + decoded.text());
                if ("ping".equalsIgnoreCase(decoded.text())) {
                    client.messages().sendText(decoded, "pong");
                }
            }
            @Override public void onBotChunk(
                    id.jawa.feature.bot.BotMessages.Chunk chunk) {
                System.out.println("Meta AI: " + chunk.assembledText());
            }
        });
        client.connect();
        client.join();
    }
}
