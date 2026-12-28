package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.event.TypedEvents;
import id.jawa.feature.messaging.MessageReceiver;

import java.util.List;

public final class Bot {
    public static void main(String[] args) throws Exception {
        String phone = ExampleSupport.arg(args, 1, null);
        JaWaClient client = ExampleSupport.client(args);
        JaWaClient.Listener pairing = ExampleSupport.pairingListener(client, phone);
        client.listener(new JaWaClient.Listener() {
            @Override public void onQr(List<String> qrs) {
                pairing.onQr(qrs);
            }

            @Override public void onPaired(String jid, String pushName, String platform) {
                pairing.onPaired(jid, pushName, platform);
            }

            @Override public void onConnected() {
                System.out.println("bot online: " + client.ownJids());
            }

            @Override public void onMessage(MessageReceiver.Decoded msg) {
                if (msg.destinationJid() != null || msg.text() == null) {
                    return;
                }
                String text = msg.text().trim();
                String chat = msg.chatJid();
                switch (text) {
                    case ".ping" -> client.messages().sendReply(msg, "pong");
                    case ".menu" -> client.messages().sendText(chat,
                        "Commands: .ping .menu .poll .react .info");
                    case ".poll" -> client.messages().sendPoll(chat, "Pick one",
                        List.of("Java", "Go", "Rust"), 1);
                    case ".react" -> client.messages().sendReaction(msg, "🔥");
                    case ".info" -> client.messages().sendText(chat,
                        "sender: " + msg.senderJid() + "\nchat: " + chat);
                    default -> {
                        if (text.startsWith(".echo ")) {
                            client.messages().sendText(chat, text.substring(6));
                        }
                    }
                }
            }

            @Override public void onGroupParticipants(TypedEvents.GroupParticipantEvent event) {
                if (event.action() == TypedEvents.GroupAction.ADD) {
                    event.participants().forEach(jid ->
                        client.messages().sendText(event.groupJid(), "Welcome " + jid));
                }
            }

            @Override public void onError(Throwable t) {
                System.err.println("error: " + t);
            }
        });
        client.connect();
        client.join();
    }
}
