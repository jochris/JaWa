package id.jawa.protocol.connection;

import javax.net.ssl.HandshakeCompletedListener;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public record ProxyConfig(Type type, String host, int port,
                          String username, String password) {

    public enum Type {
        HTTP, SOCKS5
    }

    public ProxyConfig {
        if (type == null || host == null || host.isBlank()
                || port < 1 || port > 65535) {
            throw new IllegalArgumentException(
                "proxy type, host, and a valid port are required");
        }
    }

    public static ProxyConfig http(String host, int port) {
        return new ProxyConfig(Type.HTTP, host, port, null, null);
    }

    public static ProxyConfig http(String host, int port,
                                   String username, String password) {
        return new ProxyConfig(Type.HTTP, host, port, username, password);
    }

    public static ProxyConfig socks5(String host, int port) {
        return new ProxyConfig(Type.SOCKS5, host, port, null, null);
    }

    public static ProxyConfig socks5(String host, int port,
                                     String username, String password) {
        return new ProxyConfig(Type.SOCKS5, host, port, username, password);
    }

    public static ProxyConfig parse(String url) {
        if (url == null || url.isBlank()) return null;
        URI uri = URI.create(url.trim());
        String scheme = uri.getScheme() == null ? ""
            : uri.getScheme().toLowerCase();
        Type type = switch (scheme) {
            case "http", "https" -> Type.HTTP;
            case "socks", "socks5", "socks5h" -> Type.SOCKS5;
            default -> throw new IllegalArgumentException(
                "proxy scheme must be http, https, or socks5: " + url);
        };
        String username = null;
        String password = null;
        if (uri.getUserInfo() != null) {
            String userInfo = uri.getUserInfo();
            int colon = userInfo.indexOf(':');
            if (colon >= 0) {
                username = URLDecoder.decode(
                    userInfo.substring(0, colon), StandardCharsets.UTF_8);
                password = URLDecoder.decode(
                    userInfo.substring(colon + 1), StandardCharsets.UTF_8);
            } else {
                username = URLDecoder.decode(userInfo, StandardCharsets.UTF_8);
            }
        }
        int port = uri.getPort() > 0 ? uri.getPort()
            : type == Type.HTTP ? 8080 : 1080;
        return new ProxyConfig(type, uri.getHost(), port, username, password);
    }

    public boolean hasCredentials() {
        return username != null && !username.isBlank();
    }

    public Proxy toJavaProxy() {
        Proxy.Type proxyType = type == Type.HTTP ? Proxy.Type.HTTP : Proxy.Type.SOCKS;
        return new Proxy(proxyType, new InetSocketAddress(host, port));
    }

    public java.net.ProxySelector proxySelector() {
        Proxy proxy = toJavaProxy();
        return new java.net.ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return List.of(proxy);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa,
                                      IOException ioe) {
            }
        };
    }

    public java.net.http.HttpClient.Builder httpClientBuilder(
            java.time.Duration connectTimeout) {
        java.net.http.HttpClient.Builder builder =
            java.net.http.HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .proxy(proxySelector());
        if (hasCredentials()) {
            builder.authenticator(new java.net.Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication(username(),
                        password() == null
                            ? new char[0] : password().toCharArray());
                }
            });
        }
        return builder;
    }

    public static java.net.http.HttpClient httpClient(
            ProxyConfig proxy, java.time.Duration connectTimeout) {
        if (proxy == null) {
            return java.net.http.HttpClient.newBuilder()
                .connectTimeout(connectTimeout).build();
        }
        return proxy.httpClientBuilder(connectTimeout).build();
    }

    public SSLSocketFactory socksSslSocketFactory() {
        if (type != Type.SOCKS5) {
            throw new IllegalStateException("only SOCKS5 needs a socket factory");
        }
        return new SocksSslSocketFactory(this);
    }

    static final class SocksSslSocketFactory extends SSLSocketFactory {

        private final ProxyConfig proxy;
        private final SSLSocketFactory delegate =
            (SSLSocketFactory) SSLSocketFactory.getDefault();

        SocksSslSocketFactory(ProxyConfig proxy) {
            this.proxy = proxy;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return delegate.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket() {
            return new SocksSslSocket(proxy, delegate);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            Socket socket = createSocket();
            socket.connect(new InetSocketAddress(host, port));
            return socket;
        }

        @Override
        public Socket createSocket(String host, int port,
                                   InetAddress localHost, int localPort)
                throws IOException {
            Socket socket = createSocket();
            socket.bind(new InetSocketAddress(localHost, localPort));
            socket.connect(new InetSocketAddress(host, port));
            return socket;
        }

        @Override
        public Socket createSocket(InetAddress host, int port)
                throws IOException {
            Socket socket = createSocket();
            socket.connect(new InetSocketAddress(host, port));
            return socket;
        }

        @Override
        public Socket createSocket(InetAddress address, int port,
                                   InetAddress localAddress, int localPort)
                throws IOException {
            Socket socket = createSocket();
            socket.bind(new InetSocketAddress(localAddress, localPort));
            socket.connect(new InetSocketAddress(address, port));
            return socket;
        }

        @Override
        public Socket createSocket(Socket socket, String host, int port,
                                   boolean autoClose) throws IOException {
            return delegate.createSocket(socket, host, port, autoClose);
        }
    }

    static final class SocksSslSocket extends SSLSocket {

        private final ProxyConfig proxy;
        private final SSLSocketFactory delegateFactory;
        private final List<HandshakeCompletedListener> listeners =
            new ArrayList<>();
        private SSLSocket layered;
        private String[] enabledCipherSuites;
        private String[] enabledProtocols;
        private SSLParameters sslParameters;
        private boolean useClientMode = true;
        private boolean needClientAuth;
        private boolean wantClientAuth;
        private boolean enableSessionCreation = true;
        private int soTimeout;

        SocksSslSocket(ProxyConfig proxy, SSLSocketFactory delegateFactory) {
            this.proxy = proxy;
            this.delegateFactory = delegateFactory;
        }

        @Override
        public void connect(SocketAddress endpoint) throws IOException {
            connect(endpoint, 0);
        }

        @Override
        public void connect(SocketAddress endpoint, int timeout)
                throws IOException {
            if (layered != null) throw new IOException("already connected");
            if (!(endpoint instanceof InetSocketAddress target)) {
                throw new IOException("unsupported endpoint: " + endpoint);
            }
            java.net.Authenticator authenticator = null;
            if (proxy.hasCredentials()) {
                authenticator = new java.net.Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(proxy.username(),
                            proxy.password() == null
                                ? new char[0] : proxy.password().toCharArray());
                    }
                };
            }
            Socket plain = authenticator == null
                ? new Socket(proxy.toJavaProxy())
                : new Socket(proxy.toJavaProxy());
            if (authenticator != null) {
                java.net.Authenticator.setDefault(authenticator);
            }
            try {
                plain.connect(target, timeout);
            } finally {
                if (authenticator != null) {
                    java.net.Authenticator.setDefault(null);
                }
            }
            String host = target.getHostString();
            layered = (SSLSocket) delegateFactory.createSocket(
                plain, host, target.getPort(), true);
            if (enabledCipherSuites != null) {
                layered.setEnabledCipherSuites(enabledCipherSuites);
            }
            if (enabledProtocols != null) {
                layered.setEnabledProtocols(enabledProtocols);
            }
            if (sslParameters != null) layered.setSSLParameters(sslParameters);
            layered.setUseClientMode(useClientMode);
            layered.setNeedClientAuth(needClientAuth);
            layered.setWantClientAuth(wantClientAuth);
            layered.setEnableSessionCreation(enableSessionCreation);
            if (soTimeout > 0) layered.setSoTimeout(soTimeout);
            for (HandshakeCompletedListener listener : listeners) {
                layered.addHandshakeCompletedListener(listener);
            }
            layered.startHandshake();
        }

        private SSLSocket requireLayered() throws IOException {
            if (layered == null) throw new IOException("socket is not connected");
            return layered;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            return requireLayered().getInputStream();
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            return requireLayered().getOutputStream();
        }

        @Override
        public synchronized void close() throws IOException {
            if (layered != null) layered.close();
            super.close();
        }

        @Override
        public boolean isConnected() {
            return layered != null && layered.isConnected();
        }

        @Override
        public boolean isClosed() {
            return layered != null ? layered.isClosed() : super.isClosed();
        }

        @Override
        public InetAddress getInetAddress() {
            return layered != null ? layered.getInetAddress() : null;
        }

        @Override
        public InetAddress getLocalAddress() {
            return layered != null ? layered.getLocalAddress() : null;
        }

        @Override
        public int getPort() {
            return layered != null ? layered.getPort() : 0;
        }

        @Override
        public int getLocalPort() {
            return layered != null ? layered.getLocalPort() : 0;
        }

        @Override
        public SocketAddress getRemoteSocketAddress() {
            return layered != null ? layered.getRemoteSocketAddress() : null;
        }

        @Override
        public SocketAddress getLocalSocketAddress() {
            return layered != null ? layered.getLocalSocketAddress() : null;
        }

        @Override
        public void setSoTimeout(int timeout) throws java.net.SocketException {
            soTimeout = timeout;
            if (layered != null) layered.setSoTimeout(timeout);
        }

        @Override
        public int getSoTimeout() throws java.net.SocketException {
            return layered != null ? layered.getSoTimeout() : soTimeout;
        }

        @Override
        public void setTcpNoDelay(boolean on) throws java.net.SocketException {
            if (layered != null) layered.setTcpNoDelay(on);
            super.setTcpNoDelay(on);
        }

        @Override
        public boolean getTcpNoDelay() throws java.net.SocketException {
            return layered != null ? layered.getTcpNoDelay() : super.getTcpNoDelay();
        }

        @Override
        public void setKeepAlive(boolean on) throws java.net.SocketException {
            if (layered != null) layered.setKeepAlive(on);
            super.setKeepAlive(on);
        }

        @Override
        public boolean getKeepAlive() throws java.net.SocketException {
            return layered != null ? layered.getKeepAlive() : super.getKeepAlive();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegateFactory.getSupportedCipherSuites();
        }

        @Override
        public String[] getEnabledCipherSuites() {
            return layered != null ? layered.getEnabledCipherSuites()
                : enabledCipherSuites;
        }

        @Override
        public void setEnabledCipherSuites(String[] suites) {
            enabledCipherSuites = suites;
            if (layered != null) layered.setEnabledCipherSuites(suites);
        }

        @Override
        public String[] getSupportedProtocols() {
            if (layered != null) return layered.getSupportedProtocols();
            try (Socket socket = delegateFactory.createSocket()) {
                return ((SSLSocket) socket).getSupportedProtocols();
            } catch (IOException e) {
                return new String[0];
            }
        }

        @Override
        public String[] getEnabledProtocols() {
            return layered != null ? layered.getEnabledProtocols()
                : enabledProtocols;
        }

        @Override
        public void setEnabledProtocols(String[] protocols) {
            enabledProtocols = protocols;
            if (layered != null) layered.setEnabledProtocols(protocols);
        }

        @Override
        public SSLSession getSession() {
            return layered != null ? layered.getSession() : null;
        }

        @Override
        public SSLParameters getSSLParameters() {
            return layered != null ? layered.getSSLParameters()
                : sslParameters != null ? sslParameters : super.getSSLParameters();
        }

        @Override
        public void setSSLParameters(SSLParameters parameters) {
            sslParameters = parameters;
            if (layered != null) layered.setSSLParameters(parameters);
        }

        @Override
        public void addHandshakeCompletedListener(
                HandshakeCompletedListener listener) {
            listeners.add(listener);
            if (layered != null) layered.addHandshakeCompletedListener(listener);
        }

        @Override
        public void removeHandshakeCompletedListener(
                HandshakeCompletedListener listener) {
            listeners.remove(listener);
            if (layered != null) {
                layered.removeHandshakeCompletedListener(listener);
            }
        }

        @Override
        public void startHandshake() throws IOException {
            requireLayered().startHandshake();
        }

        @Override
        public void setUseClientMode(boolean mode) {
            useClientMode = mode;
            if (layered != null) layered.setUseClientMode(mode);
        }

        @Override
        public boolean getUseClientMode() {
            return layered != null ? layered.getUseClientMode() : useClientMode;
        }

        @Override
        public void setNeedClientAuth(boolean need) {
            needClientAuth = need;
            if (layered != null) layered.setNeedClientAuth(need);
        }

        @Override
        public boolean getNeedClientAuth() {
            return layered != null ? layered.getNeedClientAuth() : needClientAuth;
        }

        @Override
        public void setWantClientAuth(boolean want) {
            wantClientAuth = want;
            if (layered != null) layered.setWantClientAuth(want);
        }

        @Override
        public boolean getWantClientAuth() {
            return layered != null ? layered.getWantClientAuth() : wantClientAuth;
        }

        @Override
        public void setEnableSessionCreation(boolean flag) {
            enableSessionCreation = flag;
            if (layered != null) layered.setEnableSessionCreation(flag);
        }

        @Override
        public boolean getEnableSessionCreation() {
            return layered != null ? layered.getEnableSessionCreation()
                : enableSessionCreation;
        }
    }
}
