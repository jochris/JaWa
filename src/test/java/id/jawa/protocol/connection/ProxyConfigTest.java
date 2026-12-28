package id.jawa.protocol.connection;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProxyConfigTest {

    @Test
    void parsesHttpAndSocksUrls() {
        ProxyConfig http = ProxyConfig.parse(
            "http://user:pass@proxy.example.com:3128");
        assertThat(http.type()).isEqualTo(ProxyConfig.Type.HTTP);
        assertThat(http.host()).isEqualTo("proxy.example.com");
        assertThat(http.port()).isEqualTo(3128);
        assertThat(http.username()).isEqualTo("user");
        assertThat(http.hasCredentials()).isTrue();

        ProxyConfig socks = ProxyConfig.parse("socks5://127.0.0.1:1080");
        assertThat(socks.type()).isEqualTo(ProxyConfig.Type.SOCKS5);
        assertThat(socks.toJavaProxy().type()).isEqualTo(java.net.Proxy.Type.SOCKS);
        assertThat(socks.socksSslSocketFactory()).isNotNull();

        assertThat(ProxyConfig.parse(null)).isNull();
        assertThatThrownBy(() -> ProxyConfig.parse("ftp://127.0.0.1:21"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ProxyConfig.http("127.0.0.1", 0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void frameSocketCarriesProxy() {
        ProxyConfig proxy = ProxyConfig.socks5("127.0.0.1", 1080);
        FrameSocket socket = new FrameSocket(null, "wss://example.com/ws", proxy);
        assertThat(socket.proxy()).isEqualTo(proxy);
        assertThat(socket.wsUrl()).isEqualTo("wss://example.com/ws");
    }
}
