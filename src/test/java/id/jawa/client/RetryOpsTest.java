package id.jawa.client;

import id.jawa.domain.store.FileAuthStore;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RetryOpsTest {

    @Test
    void duplicateRetryCountDroppedAndCacheMissDoesNotCharge(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        String key = "628111@s.whatsapp.net\n628111:2@s.whatsapp.net\nM1";
        long now = System.currentTimeMillis();
        client.incomingRetryCounters.put(key,
            new JaWaClient.RetryCounter(1, 2, now));
        var request = new RetryManager.RetryRequest(
            "628111@s.whatsapp.net", "628111:2@s.whatsapp.net", null,
            "M1", 2, 0, false, false, false);
        client.retryOps.handleRetryRequest(
            new BinaryNode("receipt", Map.of("id", "M1"), null), request);
        assertThat(client.incomingRetryCounters.get(key).count()).isEqualTo(1);

        client.incomingRetryCounters.put(key, new JaWaClient.RetryCounter(
            10, 10, now - RetryOps.RETRY_COUNTER_TTL_MS - 1));
        var fresh = new RetryManager.RetryRequest(
            "628111@s.whatsapp.net", "628111:2@s.whatsapp.net", null,
            "M1", 1, 0, false, false, false);
        client.retryOps.handleRetryRequest(
            new BinaryNode("receipt", Map.of("id", "M1"), null), fresh);
        assertThat(client.incomingRetryCounters.get(key).count()).isEqualTo(10);
    }
}
