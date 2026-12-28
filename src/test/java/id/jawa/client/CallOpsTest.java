package id.jawa.client;

import id.jawa.domain.store.FileAuthStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class CallOpsTest {

    @Test
    void pnWithoutMappingUsesLidFromUsyncLookup(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        var resolved = client.callOps.resolveCallPeer("628111@s.whatsapp.net",
            pn -> CompletableFuture.completedFuture(Optional.of("999@lid")));
        assertThat(resolved.join()).isEqualTo("999@lid");
    }

    @Test
    void pnWithoutLidFallsBackToPn(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        var resolved = client.callOps.resolveCallPeer("628111:2@s.whatsapp.net",
            pn -> CompletableFuture.completedFuture(Optional.empty()));
        assertThat(resolved.join()).isEqualTo("628111@s.whatsapp.net");
    }

    @Test
    void lidPeerSkipsLookup(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        AtomicBoolean called = new AtomicBoolean();
        var resolved = client.callOps.resolveCallPeer("999:2@lid", pn -> {
            called.set(true);
            return CompletableFuture.completedFuture(Optional.of("888@lid"));
        });
        assertThat(resolved.join()).isEqualTo("999@lid");
        assertThat(called).isFalse();
    }

    @Test
    void cachedMappingSkipsLookup(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        assertThat(client.learnLidMapping("999@lid", "628111@s.whatsapp.net")).isTrue();
        AtomicBoolean called = new AtomicBoolean();
        var resolved = client.callOps.resolveCallPeer("628111@s.whatsapp.net", pn -> {
            called.set(true);
            return CompletableFuture.completedFuture(Optional.empty());
        });
        assertThat(resolved.join()).isEqualTo("999@lid");
        assertThat(called).isFalse();
    }
}
