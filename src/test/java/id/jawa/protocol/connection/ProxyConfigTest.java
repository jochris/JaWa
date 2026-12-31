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
    void httpClientSelectorCarriesProxyType() {
        ProxyConfig socks = ProxyConfig.socks5("127.0.0.1", 1080);
        java.util.List<java.net.Proxy> selected = socks.proxySelector()
            .select(java.net.URI.create("https://mmg.whatsapp.net/"));
        assertThat(selected).hasSize(1);
        assertThat(selected.get(0).type()).isEqualTo(java.net.Proxy.Type.SOCKS);
        assertThat(ProxyConfig.httpClient(socks,
            java.time.Duration.ofSeconds(5))).isNotNull();
        assertThat(ProxyConfig.httpClient(null,
            java.time.Duration.ofSeconds(5))).isNotNull();

        ProxyConfig http = ProxyConfig.http("127.0.0.1", 3128, "u", "p");
        assertThat(http.proxySelector()
            .select(java.net.URI.create("https://graph.facebook.com/"))
            .get(0).type()).isEqualTo(java.net.Proxy.Type.HTTP);
    }

    @Test
    void mediaHttpCarriesProxy() {
        ProxyConfig socks = ProxyConfig.socks5("127.0.0.1", 1080);
        try {
            id.jawa.feature.media.MediaUploader.setProxy(socks);
            id.jawa.feature.media.MediaDownloader.setProxy(socks);
            assertThat(id.jawa.feature.media.MediaUploader.proxy())
                .isEqualTo(socks);
            assertThat(id.jawa.feature.media.MediaDownloader.proxy())
                .isEqualTo(socks);
        } finally {
            id.jawa.feature.media.MediaUploader.setProxy(null);
            id.jawa.feature.media.MediaDownloader.setProxy(null);
        }
    }

    @Test
    void frameSocketCarriesProxy() {
        ProxyConfig proxy = ProxyConfig.socks5("127.0.0.1", 1080);
        FrameSocket socket = new FrameSocket(null, "wss://example.com/ws", proxy);
        assertThat(socket.proxy()).isEqualTo(proxy);
        assertThat(socket.wsUrl()).isEqualTo("wss://example.com/ws");
    }
}
