package io.saasforge.file.adapter.storage.tencent;

import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageManagedCredentialPort;
import okhttp3.OkHttpClient;

import javax.net.SocketFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.util.List;

/** Redirects one canonical COS socket to an owned TLS peer. URL, Host, SNI and verification stay native. */
public final class OwnedLegacyCosTransport {
    private OwnedLegacyCosTransport() { }

    public static ManagedTencentCosObjectStorage create(Target target, StorageManagedCredentialPort credentials, Clock clock,
            InetSocketAddress peer, SSLContext clientTls, X509TrustManager trust) {
        var origin = ManagedTencentCosObjectStorage.legacyRegionalEndpoint(target.bucket(), target.region());
        if (!origin.toString().equals(target.endpoint()) || peer.getAddress() == null || !peer.getAddress().isLoopbackAddress())
            throw new IllegalArgumentException("Canonical COS target and owned loopback peer required");
        var client = new OkHttpClient.Builder().dns(host -> {
            if (!origin.getHost().equals(host)) throw new UnknownHostException(host);
            return List.of(peer.getAddress());
        }).socketFactory(new LoopbackSocketFactory(peer)).sslSocketFactory(clientTls.getSocketFactory(), trust);
        return new ManagedTencentCosObjectStorage(target, credentials, clock, client);
    }

    private static final class LoopbackSocketFactory extends SocketFactory {
        private final InetSocketAddress peer;

        private LoopbackSocketFactory(InetSocketAddress peer) {
            this.peer = peer;
        }

        @Override public Socket createSocket() {
            return new Socket() {
                @Override public void connect(SocketAddress address, int timeout) throws IOException {
                    if (!new InetSocketAddress(peer.getAddress(), 443).equals(address))
                        throw new IOException("Unexpected COS socket destination");
                    super.connect(peer, timeout);
                }
            };
        }

        @Override public Socket createSocket(String host, int port) throws IOException { throw denied(); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException { throw denied(); }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException { throw denied(); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException { throw denied(); }

        private static IOException denied() { return new IOException("Expected an unconnected COS socket"); }
    }
}
