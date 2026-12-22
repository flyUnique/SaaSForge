package io.saasforge.httpclient.adapter.http;

import com.sun.net.httpserver.HttpsServer;
import com.sun.net.httpserver.HttpsConfigurator;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpTransport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.net.ssl.SSLContext;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PinnedHttpTransportTest {
    @TempDir static Path directory;
    static HttpsServer server;
    static PinnedHttpTransport transport;
    static java.util.concurrent.ExecutorService executor;
    static final AtomicInteger calls=new AtomicInteger();
    @BeforeAll static void setup() throws Exception {
        Path store=directory.resolve("test.p12");
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),"-genkeypair","-alias","test","-keyalg","RSA","-storetype","PKCS12","-keystore",store.toString(),"-storepass","changeit","-keypass","changeit","-dname","CN=pinned.example","-ext","SAN=dns:localhost,dns:pinned.example","-validity","1").redirectErrorStream(true).redirectOutput(directory.resolve("keytool.log").toFile()).start();
        assertThat(process.waitFor()).isZero();
        var keys=KeyStore.getInstance("PKCS12");
        try(var input=Files.newInputStream(store)) { keys.load(input,"changeit".toCharArray()); }
        var keyManagers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());keyManagers.init(keys,"changeit".toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trust.init(keys);
        var ssl=SSLContext.getInstance("TLS");ssl.init(keyManagers.getKeyManagers(),trust.getTrustManagers(),null);
        server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setHttpsConfigurator(new HttpsConfigurator(ssl));
        executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();server.setExecutor(executor);
        server.createContext("/",exchange->{
            calls.incrementAndGet();
            if(exchange.getRequestURI().getPath().equals("/slow")) try { Thread.sleep(500); } catch(InterruptedException ignored) { Thread.currentThread().interrupt(); }
            byte[] body=exchange.getRequestURI().getPath().equals("/large")?new byte[2048]:"payload".getBytes();
            int status=exchange.getRequestURI().getPath().equals("/redirect")?302:503;
            if(exchange.getRequestURI().getPath().equals("/duplicate")) exchange.getResponseHeaders().add("X-Keep","second");
            exchange.getResponseHeaders().set("Location","https://other.example/target");exchange.getResponseHeaders().add("X-Keep","yes");
            try { exchange.sendResponseHeaders(status,body.length);exchange.getResponseBody().write(body); } finally { exchange.close(); }
        });server.start();
        transport=new PinnedHttpTransport(new BoundedPinnedHttpTransport(ssl),Clock.systemUTC());
    }
    @AfterAll static void cleanup() { if(server!=null)server.stop(0);if(executor!=null)executor.close(); }
    HttpTransport.Request request(String host,String path,int limit,Duration timeout) throws Exception {
        return new HttpTransport.Request(URI.create("https://"+host+":"+server.getAddress().getPort()+path),"POST",Map.of(),new byte[0],List.of(InetAddress.getByName("127.0.0.1")),timeout,limit,Set.of("x-keep"));
    }
    @Test void connectsOnlyToPinnedAddressWithHostnameTlsAndReturnsRawResponse() throws Exception {
        var result=transport.send(request("pinned.example","/ok",1024,Duration.ofSeconds(5)));
        assertThat(result.statusCode()).isEqualTo(503);assertThat(result.body()).isEqualTo("payload".getBytes());assertThat(result.headers()).containsExactlyEntriesOf(Map.of("x-keep","yes"));
    }
    @Test void doesNotFollowRedirectOrRetry() throws Exception {
        int before=calls.get();var result=transport.send(request("pinned.example","/redirect",1024,Duration.ofSeconds(5)));
        assertThat(result.statusCode()).isEqualTo(302);assertThat(calls.get()-before).isEqualTo(1);
    }
    @Test void responseOverflowRetainsKnownStatus() throws Exception {
        assertThatThrownBy(()->transport.send(request("pinned.example","/large",1024,Duration.ofSeconds(5))))
            .isInstanceOf(HttpCallException.class).satisfies(error->{var failure=(HttpCallException)error;assertThat(failure.outcome()).isEqualTo(HttpCallException.Outcome.RESPONSE_RECEIVED);assertThat(failure.statusCode()).isEqualTo(503);});
    }
    @Test void duplicateSelectedHeaderPreservesKnownResponse() throws Exception {
        assertThatThrownBy(()->transport.send(request("pinned.example","/duplicate",1024,Duration.ofSeconds(5))))
            .isInstanceOf(HttpCallException.class).satisfies(error->{var failure=(HttpCallException)error;assertThat(failure.outcome()).isEqualTo(HttpCallException.Outcome.RESPONSE_RECEIVED);assertThat(failure.statusCode()).isEqualTo(503);});
    }
    @Test void commonTransportRequestDoesNotExposeCredentials() throws Exception {
        var request=new BoundedPinnedHttpTransport.Request(URI.create("https://example.com/private?token=hidden"),List.of(InetAddress.getLoopbackAddress()),Map.of("Authorization","sentinel-secret"),"private-body".getBytes(),Duration.ofSeconds(1),1024);
        assertThat(request.toString()).doesNotContain("sentinel-secret","private-body","token=hidden");
    }
    @Test void interruptedResponseHasUnknownOutcomeAndWrongCertificateIsRejected() throws Exception {
        assertThatThrownBy(()->transport.send(request("pinned.example","/slow",1024,Duration.ofMillis(100))))
            .isInstanceOf(HttpCallException.class).satisfies(error->assertThat(((HttpCallException)error).outcome()).isEqualTo(HttpCallException.Outcome.OUTCOME_UNKNOWN));
        assertThatThrownBy(()->transport.send(request("wrong.example","/ok",1024,Duration.ofSeconds(5)))).isInstanceOf(HttpCallException.class);
    }
}
