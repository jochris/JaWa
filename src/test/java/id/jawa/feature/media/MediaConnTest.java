package id.jawa.feature.media;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MediaConnTest {

    @Test
    void expiryUsesShorterAuthTtlWithMargin() {
        Instant fetched = Instant.parse("2026-12-28T00:00:00Z");
        MediaConn conn = new MediaConn("auth", 3600, 100, 12,
            List.of("host.example"), fetched);
        assertThat(conn.isExpired(fetched.plusSeconds(89))).isFalse();
        assertThat(conn.isExpired(fetched.plusSeconds(90))).isTrue();
        assertThat(conn.usable()).isTrue();
    }

    @Test
    void unusableConnRejected() {
        Instant now = Instant.now();
        assertThat(new MediaConn("", 60, 30, 1, List.of("h"), now).usable()).isFalse();
        assertThat(new MediaConn("a", 0, 30, 1, List.of("h"), now).usable()).isFalse();
        assertThat(new MediaConn("a", 60, 30, 1, List.of(), now).usable()).isFalse();
    }
}
