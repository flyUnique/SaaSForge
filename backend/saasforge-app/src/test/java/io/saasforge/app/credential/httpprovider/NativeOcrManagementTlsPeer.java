package io.saasforge.app.credential.httpprovider;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.ocr.NativeOcrFixtureSignature;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;

import javax.net.SocketFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

final class NativeOcrManagementTlsPeer implements AutoCloseable {
    static final String HOST = "ocr.tencentcloudapi.com";
    static final String KEY = "fixture-managed-ocr-access";
    static final String SECRET = "fixture-managed-ocr-secret";
    static final String TOKEN = "fixture-managed-ocr-session";
    private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of(HOST));
    private final HttpsServer server;
    private final OkHttpClient transport;
    private final AtomicInteger verified = new AtomicInteger();

    NativeOcrManagementTlsPeer() throws Exception {
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
        server.createContext("/", exchange -> {
            try (exchange) {
                var raw = exchange.getRequestBody().readAllBytes();
                var headers = exchange.getRequestHeaders();
                if (!"GeneralAccurateOCR".equals(headers.getFirst("x-tc-action")) || !TOKEN.equals(headers.getFirst("x-tc-token"))
                        || !NativeOcrFixtureSignature.verifies(CloudVendor.TENCENT, exchange, raw, KEY, SECRET)) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                verified.incrementAndGet();
                byte[] reply = """
                        {"Response":{"RequestId":"operator-native-ocr","Angle":0,"TextDetections":[
                        {"DetectedText":"Verified OCR","Confidence":99,
                         "Polygon":[{"X":10,"Y":10},{"X":30,"Y":10},{"X":30,"Y":30},{"X":10,"Y":30}]}]}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(identity.keyStorePath())) {
            keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        var peer = server.getAddress();
        transport = new OkHttpClient.Builder().dns(host -> {
            if (!HOST.equals(host)) throw new UnknownHostException("Unexpected OCR fixture host");
            return List.of(peer.getAddress());
        }).socketFactory(new LoopbackSocketFactory(peer))
                .sslSocketFactory(identity.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0]).build();
        server.start();
    }

    OkHttpClient transport() { return transport; }
    int verified() { return verified.get(); }

    @Override public void close() {
        server.stop(0);
        transport.dispatcher().executorService().shutdown();
        transport.connectionPool().evictAll();
        identity.close();
    }

    private static final class LoopbackSocketFactory extends SocketFactory {
        private final InetSocketAddress peer;

        private LoopbackSocketFactory(InetSocketAddress peer) { this.peer = peer; }

        @Override public Socket createSocket() {
            return new Socket() {
                @Override public void connect(SocketAddress address, int timeout) throws IOException {
                    if (!new InetSocketAddress(peer.getAddress(), 443).equals(address)) throw denied();
                    super.connect(peer, timeout);
                }
            };
        }

        @Override public Socket createSocket(String host, int port) throws IOException { throw denied(); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException { throw denied(); }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException { throw denied(); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException { throw denied(); }

        private static IOException denied() { return new IOException("Unexpected OCR fixture socket destination"); }
    }
}
