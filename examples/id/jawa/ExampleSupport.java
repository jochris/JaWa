package id.jawa;

import id.jawa.client.JaWaClient;
import id.jawa.domain.store.FileAuthStore;
import id.jawa.feature.pairing.QrTerminal;

import java.nio.file.Path;
import java.util.List;

/** Shared session bootstrap for the topic examples. */
final class ExampleSupport {
    private ExampleSupport() {}

    static JaWaClient client(String[] args) {
        Path session = Path.of(args.length > 0 ? args[0] : "sessions/default.session");
        String base = session.toString();
        Path signal = Path.of(base.endsWith(".session")
            ? base.substring(0, base.length() - ".session".length()) + ".signal"
            : base + ".signal");
        return new JaWaClient(new FileAuthStore(session), signal)
            .autoReconnect(false);
    }

    static JaWaClient.Listener pairingListener(JaWaClient client, String phone) {
        return new JaWaClient.Listener() {
            @Override public void onQr(List<String> qrs) {
                if (phone != null && !phone.isBlank()) {
                    client.requestPairingCode(phone, null).whenComplete((code, err) -> {
                        if (err != null) System.err.println("pair code failed: " + err);
                        else System.out.println("Pair code: "
                            + code.substring(0, 4) + "-" + code.substring(4));
                    });
                } else if (!qrs.isEmpty()) {
                    System.out.print(QrTerminal.render(qrs.get(0)));
                }
            }
            @Override public void onPaired(String jid, String pushName, String platform) {
                System.out.println("paired: " + jid);
            }
            @Override public void onError(Throwable t) {
                System.err.println("error: " + t);
            }
        };
    }

    static String arg(String[] args, int index, String fallback) {
        return args.length > index ? args[index] : fallback;
    }
}
