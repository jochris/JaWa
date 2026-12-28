package id.jawa;

import id.jawa.client.JaWaClient;

public final class Newsletter {
    public static void main(String[] args) throws Exception {
        String newsletter = ExampleSupport.arg(args, 1, null);
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                if (newsletter == null) {
                    client.newsletters().create("JaWa Updates", "Release notes")
                        .whenComplete((meta, err) -> System.out.println(
                            err != null ? err : meta));
                    return;
                }
                client.newsletters().getInfo(newsletter)
                    .whenComplete((meta, err) -> System.out.println(
                        err != null ? err : meta));
                client.newsletters().sendText(newsletter, "Hello from JaWa");
                client.newsletters().getMessages(newsletter, 5)
                    .whenComplete((messages, err) -> {
                        if (err != null) {
                            System.err.println(err);
                            return;
                        }
                        messages.forEach(m -> System.out.println(m.serverId()));
                    });
            }
        });
        client.connect();
        client.join();
    }
}
