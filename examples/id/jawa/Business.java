package id.jawa;

import id.jawa.client.JaWaClient;

public final class Business {
    public static void main(String[] args) throws Exception {
        String business = ExampleSupport.arg(args, 1, null);
        if (business == null) {
            throw new IllegalArgumentException("businessJid required");
        }
        JaWaClient client = ExampleSupport.client(args);
        client.listener(new JaWaClient.Listener() {
            @Override public void onConnected() {
                client.business().getProfile(business)
                    .whenComplete((profile, err) -> System.out.println(
                        err != null ? err : profile));
                client.business().getCatalog(business)
                    .whenComplete((catalog, err) -> {
                        if (err != null) {
                            System.err.println(err);
                            return;
                        }
                        catalog.products().forEach(p -> System.out.println(
                            p.id() + " " + p.name() + " " + p.price()));
                    });
                client.business().getCollections(business, 10)
                    .whenComplete((collections, err) -> System.out.println(
                        err != null ? err : collections));
            }
        });
        client.connect();
        client.join();
    }
}
