package io.saasforge.credential.adapter.crypto;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialMtlsTransportTest {
    static ControlledHttpsIdentity serverIdentity,tenantA,tenantB,untrusted;
    static KeyStore trustedServer;
    static HttpsServer server;
    static java.util.concurrent.ExecutorService executor;
    static final AtomicInteger calls=new AtomicInteger();
    @BeforeAll static void setup() throws Exception {
        serverIdentity=ControlledHttpsIdentity.create(List.of("mtls.example"));
        tenantA=ControlledHttpsIdentity.create(List.of("tenant-a.test")); tenantB=ControlledHttpsIdentity.create(List.of("tenant-b.test"));
        untrusted=ControlledHttpsIdentity.create(List.of("untrusted.test"));
        trustedServer=KeyStore.getInstance("PKCS12");trustedServer.load(null,null);trustedServer.setCertificateEntry("server",store(serverIdentity).getCertificate("test"));
        var clients=KeyStore.getInstance("PKCS12");clients.load(null,null);
        clients.setCertificateEntry("a",store(tenantA).getCertificate("test")); clients.setCertificateEntry("b",store(tenantB).getCertificate("test"));
        var managers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());managers.init(store(serverIdentity),ControlledHttpsIdentity.PASSWORD.toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trust.init(clients);
        var ssl=SSLContext.getInstance("TLS");ssl.init(managers.getKeyManagers(),trust.getTrustManagers(),null);
        server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setHttpsConfigurator(new HttpsConfigurator(ssl) {
            @Override public void configure(HttpsParameters parameters) {
                var configuration=ssl.getDefaultSSLParameters();configuration.setNeedClientAuth(true);parameters.setSSLParameters(configuration);
            }
        });
        executor=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();server.setExecutor(executor);
        server.createContext("/",exchange->{
            calls.incrementAndGet(); var peer=((com.sun.net.httpserver.HttpsExchange)exchange).getSSLSession().getPeerPrincipal().getName();
            byte[] body=peer.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });server.start();
    }
    @AfterAll static void cleanup() {
        if(server!=null)server.stop(0);if(executor!=null)executor.close();
        for(var identity:new ControlledHttpsIdentity[]{serverIdentity,tenantA,tenantB,untrusted})if(identity!=null)identity.close();
    }
    @Test void realMutualTlsUsesAnIndependentIdentityAndContextForEachMaterial() throws Exception {
        var factory=new CredentialTlsIdentityFactory(Clock.systemUTC(),trustedServer);
        var a=factory.create(material(tenantA));var b=factory.create(material(tenantB));
        assertThat(a.sslContext()).isNotSameAs(b.sslContext());assertThat(a.fingerprint()).isNotEqualTo(b.fingerprint());
        int before=calls.get();
        assertThat(send(a.sslContext(),"mtls.example")).contains("tenant-a.test");
        assertThat(send(b.sslContext(),"mtls.example")).contains("tenant-b.test");
        assertThat(send(a.sslContext(),"mtls.example")).contains("tenant-a.test");
        assertThat(calls.get()-before).isEqualTo(3);
        assertThat(a.toString()).doesNotContain(ControlledHttpsIdentity.PASSWORD,material(tenantA).certificate());
    }
    @Test void nativeOAuthEndpointUsesTheExplicitTlsIdentityAndRefusesMissingIdentity() throws Exception {
        var f=io.saasforge.credential.testsupport.OAuthTestFixture.clientCredentials(java.util.Set.of("read"),null);
        f.clock.advance(java.time.Duration.between(f.clock.instant(),java.time.Instant.now()).getSeconds()+1);
        Long id=f.prepare(); var operation=f.oauth.operation(f.scope,id,false).orElseThrow().startExecution(id,1,f.clock.instant());
        var c=f.oauth.registration(f.scope,f.credentialId,false).orElseThrow().configuration();
        var config=new io.saasforge.credential.core.oauth.model.OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),
                new io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.Endpoints(null,URI.create("https://mtls.example:"+server.getAddress().getPort()+"/token"),null,null),
                c.allowedScopes(),c.allowedAudiences(),new io.saasforge.credential.core.oauth.model.OAuthClientConfiguration.TokenPolicy(null,10,65536,42L,true,true),c.authorizationPolicy());
        var endpoint=new io.saasforge.credential.adapter.oauth.BoundedOAuthTokenEndpoint(new BoundedPinnedHttpTransport(),
                (host,budget)->List.of(InetAddress.getByName("127.0.0.1")),f.clock);
        var identity=new CredentialTlsIdentityFactory(Clock.systemUTC(),trustedServer).create(material(tenantA));
        var client=new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"controlled-secret",null);
        int before=calls.get();
        var request=new io.saasforge.credential.port.oauth.OAuthTokenEndpointPort.Request(operation,config,client,null,null,null,null,identity.sslContext());
        try(var prepared=endpoint.prepare(request)) {
            assertThat(new String(prepared.send().body(),StandardCharsets.UTF_8)).contains("tenant-a.test");
            assertThatThrownBy(prepared::send).isInstanceOf(io.saasforge.credential.port.oauth.OAuthTokenEndpointPort.Failure.class);
        }
        assertThatThrownBy(()->endpoint.prepare(new io.saasforge.credential.port.oauth.OAuthTokenEndpointPort.Request(operation,config,client,null,null,null,null)))
                .isInstanceOf(io.saasforge.credential.port.oauth.OAuthTokenEndpointPort.Failure.class);
        assertThat(calls.get()-before).isEqualTo(1);
    }
    @Test void wrongHostnameUntrustedClientAndDefaultServerTrustNeverBypassTlsValidationOrRetry() throws Exception {
        var factory=new CredentialTlsIdentityFactory(Clock.systemUTC(),trustedServer);int before=calls.get();
        assertThatThrownBy(()->send(factory.create(material(tenantA)).sslContext(),"wrong.example")).isInstanceOf(BoundedPinnedHttpTransport.Failure.class);
        assertThatThrownBy(()->send(factory.create(material(untrusted)).sslContext(),"mtls.example")).isInstanceOf(BoundedPinnedHttpTransport.Failure.class);
        assertThatThrownBy(()->send(new CredentialTlsIdentityFactory(Clock.systemUTC()).create(material(tenantA)).sslContext(),"mtls.example")).isInstanceOf(BoundedPinnedHttpTransport.Failure.class);
        assertThat(calls.get()).isEqualTo(before);
    }
    @Test void materialValidationRejectsExpiredNotYetValidWrongPasswordMismatchedKeyAndAmbiguousContainer() throws Exception {
        var certificate=(X509Certificate)store(tenantA).getCertificate("test");
        assertThatThrownBy(()->new CredentialTlsIdentityFactory(Clock.fixed(certificate.getNotAfter().toInstant().plusSeconds(1),ZoneOffset.UTC),trustedServer).create(material(tenantA))).hasMessageContaining("CREDENTIAL_CERTIFICATE_");
        assertThatThrownBy(()->new CredentialTlsIdentityFactory(Clock.fixed(certificate.getNotBefore().toInstant().minusSeconds(1),ZoneOffset.UTC),trustedServer).create(material(tenantA))).hasMessageContaining("CREDENTIAL_CERTIFICATE_");
        var factory=new CredentialTlsIdentityFactory(Clock.systemUTC(),trustedServer);
        var encoded=material(tenantA).certificate();
        assertThatThrownBy(()->factory.create(new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,encoded,null,"wrong-password"))).hasMessageContaining("CREDENTIAL_CERTIFICATE_");
        String pem="-----BEGIN CERTIFICATE-----\n"+Base64.getMimeEncoder().encodeToString(certificate.getEncoded())+"\n-----END CERTIFICATE-----";
        String wrongKey=Base64.getEncoder().encodeToString(store(tenantB).getKey("test",ControlledHttpsIdentity.PASSWORD.toCharArray()).getEncoded());
        assertThatThrownBy(()->factory.create(new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PEM,pem,wrongKey,null))).hasMessageContaining("CREDENTIAL_CERTIFICATE_");
        var both=store(tenantA);both.setKeyEntry("second",store(tenantB).getKey("test",ControlledHttpsIdentity.PASSWORD.toCharArray()),ControlledHttpsIdentity.PASSWORD.toCharArray(),store(tenantB).getCertificateChain("test"));
        var bytes=new ByteArrayOutputStream();both.store(bytes,ControlledHttpsIdentity.PASSWORD.toCharArray());
        assertThatThrownBy(()->factory.create(new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,Base64.getEncoder().encodeToString(bytes.toByteArray()),null,ControlledHttpsIdentity.PASSWORD))).hasMessageContaining("CREDENTIAL_CERTIFICATE_");
    }
    private static CredentialMaterial.ClientCertificate material(ControlledHttpsIdentity identity) throws Exception {
        return new CredentialMaterial.ClientCertificate(CredentialMaterial.CertificateFormat.PKCS12,Base64.getEncoder().encodeToString(Files.readAllBytes(identity.keyStorePath())),null,ControlledHttpsIdentity.PASSWORD);
    }
    private static KeyStore store(ControlledHttpsIdentity identity) throws Exception {
        var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(identity.keyStorePath())){keys.load(input,ControlledHttpsIdentity.PASSWORD.toCharArray());}return keys;
    }
    private static String send(SSLContext ssl,String host) throws Exception {
        var request=new BoundedPinnedHttpTransport.Request(URI.create("https://"+host+":"+server.getAddress().getPort()+"/"),List.of(InetAddress.getByName("127.0.0.1")),Map.of(),new byte[0],Duration.ofSeconds(3),4096);
        return new String(new BoundedPinnedHttpTransport(ssl).post(request).body(),StandardCharsets.UTF_8);
    }
}
