<h1 align="center"><img alt="JaWa" src="assets/logo.png" height="75" /></h1>

[![build](https://github.com/jochris/JaWa/actions/workflows/build.yml/badge.svg)](https://github.com/jochris/JaWa/actions/workflows/build.yml)
[![license](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.jochris/JaWa)](https://central.sonatype.com/artifact/io.github.jochris/JaWa)

JaWa is a Java library for the WhatsApp Web multi-device protocol. It lets a Java application connect as a linked WhatsApp device, so backend services and bots can send and receive messages, work with groups and channels, handle media, and use the other WhatsApp features exposed by the protocol, all from ordinary Java code.

JaWa speaks the protocol directly: the WebSocket transport, the Noise handshake, the binary node codec, and the Signal end-to-end encryption are implemented in the library itself. Pairing works with a QR code, a phone pairing code, or a passkey, and the session is persisted so the application can reconnect without pairing again.

## Documentation

Full documentation, guides, examples, and the complete API reference live at:

**https://jawa.devs.surf**

## Installation

Maven:

```xml
<dependency>
    <groupId>io.github.jochris</groupId>
    <artifactId>JaWa</artifactId>
    <version>0.1.0</version>
</dependency>
```

Gradle:

```groovy
implementation 'io.github.jochris:JaWa:0.1.0'
```

## Quick start

```java
import id.jawa.client.JaWaClient;
import id.jawa.domain.store.FileAuthStore;

import java.nio.file.Path;
import java.util.List;

public static void main(String[] args) throws Exception {
    JaWaClient client = new JaWaClient(
            new FileAuthStore(Path.of("sessions/default.session")),
            Path.of("sessions/default.signal"));

    client.listener(new JaWaClient.Listener() {
        @Override public void onQr(List<String> qrs) {
            // Pair with the QR, or request a phone pairing code instead:
            // client.requestPairingCode("628123456789", null);
        }

        @Override public void onPaired(String jid, String pushName, String platform) {
            System.out.println("paired: " + jid);
        }
    });

    client.connect();
    client.join();
}
```

Once paired, sending a message is one call:

```java
client.messages().sendText(chatJid, "Hello from JaWa!");
```

See the [documentation](https://jawa.devs.surf) for pairing, messaging, media, groups, newsletters, business tools, events, and everything else.

## License

MIT. See [LICENSE](LICENSE).

[![Powered by Devs.Surf](https://devs.surf/badges/powered-by.svg)](https://devs.surf)
