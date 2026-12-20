package id.jawa;

import id.jawa.client.JaWaClient;

/** Smallest JaWa program: build a client and print its state. */
public final class Basic {
    public static void main(String[] args) {
        JaWaClient client = ExampleSupport.client(args);
        System.out.println("own jids: " + client.ownJids());
        System.out.println("reporting tokens: " + client.sendReportingTokens());
    }
}
