package id.jawa;

import id.jawa.client.JaWaClient;

/**
 * Pair with QR, or with a phone number for a pairing code.
 * Usage: Pair [session] [phone]
 */
public final class Pair {
    public static void main(String[] args) throws Exception {
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                System.out.println("connected as " + client.ownJids());
            }
            @Override public void onQr(java.util.List<String> qrs) {
                ExampleSupport.pairingListener(client,
                    ExampleSupport.arg(args, 1, null)).onQr(qrs);
            }
            @Override public void onPaired(String jid, String name, String platform) {
                System.out.println("paired: " + jid);
            }
        });
        client.connect();
        client.join();
    }
}
