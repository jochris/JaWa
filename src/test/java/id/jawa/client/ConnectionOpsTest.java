package id.jawa.client;

import id.jawa.domain.store.FileAuthStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConnectionOpsTest {

    @Test
    void failedConnectDoesNotBrickClient(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")))
            .autoReconnect(false)
            .wsUrl("ws://127.0.0.1:1/ws");
        assertThatThrownBy(client::connect).isNotInstanceOf(IllegalStateException.class);
        assertThat(client.frame).isNull();
        client.disconnect();
        assertThatThrownBy(client::connect).isNotInstanceOf(IllegalStateException.class);
        assertThat(client.frame).isNull();
        assertThat(client.closing.get()).isFalse();
    }
}
