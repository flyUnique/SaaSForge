package io.saasforge.credential.core.oauth;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.credential.adapter.oauth.BoundedOAuthTokenEndpoint;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import io.saasforge.credential.testsupport.OAuthTestFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OAuthNativeEndpointTest {
    static io.saasforge.testsupport.ControlledHttpsIdentity identity;
    static HttpsServer server;
    static SSLContext ssl;
    static java.util.concurrent.ExecutorService executor;
    static final AtomicInteger calls = new AtomicInteger();
    static volatile String receivedBody;
    static volatile String receivedAuthorization;
    static volatile String contentType;
    @BeforeAll static void setup() throws Exception {
        identity = io.saasforge.testsupport.ControlledHttpsIdentity.create(List.of("oauth.example"));
        ssl = identity.sslContext();
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0); server.setHttpsConfigurator(new HttpsConfigurator(ssl));
        executor = Executors.newVirtualThreadPerTaskExecutor(); server.setExecutor(executor);
        server.createContext("/",exchange -> {
            calls.incrementAndGet();
            receivedBody = new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            receivedAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/slow")) try { Thread.sleep(1500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            byte[] body = path.equals("/large") ? new byte[70_000] : "{\"access_token\":\"access-local\",\"token_type\":\"Bearer\",\"expires_in\":60,\"refresh_token\":\"refresh-local\"}".getBytes(StandardCharsets.UTF_8);
            int status = path.equals("/redirect") ? 302 : 200;
            exchange.getResponseHeaders().set("Location","https://other.example/token");
            exchange.getResponseHeaders().set("Content-Type","application/json");
            try { exchange.sendResponseHeaders(status,body.length); exchange.getResponseBody().write(body); }
            finally { exchange.close(); }
        }); server.start();
    }
    @AfterAll static void cleanup() { if (server != null) server.stop(0); if (executor != null) executor.close(); if (identity != null) identity.close(); }

    @Test void formEncodingClientAuthenticationAndPinnedHttpsKeepTheOriginalHostname() throws Exception {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"),null);
        var endpoint = endpoint(f);
        var request = request(f,"oauth.example","/token",true,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"s e:c",null);
        int before = calls.get();
        try (var prepared = endpoint.prepare(request)) {
            assertThat(calls.get()).isEqualTo(before);
            assertThat(prepared.send().status()).isEqualTo(200);
            assertThatThrownBy(prepared::send).hasMessageContaining("OAUTH_ENDPOINT_UNAVAILABLE");
        }
        assertThat(calls.get()-before).isEqualTo(1);
        assertThat(contentType).startsWith("application/x-www-form-urlencoded");
        assertThat(receivedAuthorization).isEqualTo("Basic "+Base64.getEncoder().encodeToString("client%3Aid:s+e%3Ac".getBytes(StandardCharsets.UTF_8)));
        assertThat(form(receivedBody)).containsEntry("grant_type","client_credentials").containsEntry("scope","read").doesNotContainKeys("client_secret");
        assertThat(request.toString()).doesNotContain("s e:c");
    }

    @Test void postAndPrivateKeyJwtUseOnlyRegisteredEndpointsAndNumericShortLivedClaims() throws Exception {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"),null);
        try (var prepared = endpoint(f).prepare(request(f,"oauth.example","/token",true,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_POST,"post-secret",null))) { prepared.send(); }
        assertThat(receivedAuthorization).isNull();
        assertThat(form(receivedBody)).containsEntry("client_secret","post-secret").containsEntry("client_id","client:id");
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); var keys = generator.generateKeyPair();
        String privateKey = Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
        var request = request(f,"oauth.example","/token",true,CredentialMaterial.ClientAuthentication.PRIVATE_KEY_JWT,null,
                new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.RSA_PKCS8,privateKey));
        try (var prepared = endpoint(f).prepare(request)) { prepared.send(); }
        var parameters = form(receivedBody);
        assertThat(parameters).containsEntry("client_assertion_type","urn:ietf:params:oauth:client-assertion-type:jwt-bearer");
        String[] jwt = parameters.get("client_assertion").split("\\.");
        var claims = new JsonMapper().readTree(Base64.getUrlDecoder().decode(jwt[1]));
        assertThat(claims.get("iss").asString()).isEqualTo("client:id");
        assertThat(claims.get("sub").asString()).isEqualTo("client:id");
        assertThat(claims.get("aud").asString()).isEqualTo(request.configuration().endpoints().token().toString());
        assertThat(claims.get("iat").isIntegralNumber()).isTrue();
        assertThat(claims.get("exp").longValue()-claims.get("iat").longValue()).isBetween(1L,10L);
        assertThat(Base64.getUrlDecoder().decode(claims.get("jti").asString())).hasSizeGreaterThanOrEqualTo(32);
        var verifier = Signature.getInstance("SHA256withRSA"); verifier.initVerify(keys.getPublic());
        verifier.update((jwt[0]+"."+jwt[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verifier.verify(Base64.getUrlDecoder().decode(jwt[2]))).isTrue();
    }

    @Test void privateAddressesRequirePolicyAndRedirectsOverflowTimeoutAndWrongHostNeverRetry() throws Exception {
        var f = OAuthTestFixture.clientCredentials(Set.of("read"),null);
        assertThatThrownBy(() -> endpoint(f).prepare(request(f,"oauth.example","/token",false,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"secret",null)))
                .isInstanceOf(OAuthTokenEndpointPort.Failure.class).satisfies(e -> assertThat(((OAuthTokenEndpointPort.Failure)e).definitelyNotSent()).isTrue());
        int before = calls.get();
        try (var prepared = endpoint(f).prepare(request(f,"oauth.example","/redirect",true,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"secret",null))) {
            assertThat(prepared.send().status()).isEqualTo(302);
        }
        assertThat(calls.get()-before).isEqualTo(1);
        for (String path : List.of("/large","/slow")) {
            var request = request(f,"oauth.example",path,true,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"secret",null);
            before = calls.get();
            try (var prepared = endpoint(f).prepare(request)) {
                assertThatThrownBy(prepared::send).isInstanceOf(OAuthTokenEndpointPort.Failure.class)
                        .satisfies(e -> assertThat(((OAuthTokenEndpointPort.Failure)e).definitelyNotSent()).isFalse());
            }
            assertThat(calls.get()-before).isEqualTo(1);
        }
        try (var prepared = endpoint(f).prepare(request(f,"wrong.example","/token",true,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"secret",null))) {
            assertThatThrownBy(prepared::send).isInstanceOf(OAuthTokenEndpointPort.Failure.class);
        }
    }

    @Test void aRealHttpsRefreshPersistsItsReturnAndRecoversWithoutCallingTheProviderAgain() throws Exception {
        try(var pg=new io.saasforge.credential.testsupport.CredentialPostgresFixture()) {
            var oauth=new io.saasforge.credential.adapter.persistence.mybatis.oauth.MybatisOAuthRepository(
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper.class),
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper.class),
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper.class),
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper.class),
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper.class),new JsonMapper(),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(pg.jdbc));
            var bindings=new io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialBindingRepository(
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper.class),
                    pg.sql.getMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper.class),new JsonMapper());
            var f=OAuthTestFixture.authorizationCode(pg.records,bindings,oauth,pg.transactions,Set.of("read"),Set.of("read"));
            var registration=oauth.registration(f.scope,f.credentialId,false).orElseThrow();
            var c=registration.configuration();
            var config=new OAuthClientConfiguration(c.issuer(),c.clientId(),c.grantType(),c.clientAuthentication(),
                    new OAuthClientConfiguration.Endpoints(c.endpoints().authorization(),URI.create("https://oauth.example:"+server.getAddress().getPort()+"/token"),null,c.endpoints().redirect()),
                    c.allowedScopes(),c.allowedAudiences(),new OAuthClientConfiguration.TokenPolicy(null,10,65536,null,true,false),c.authorizationPolicy());
            pg.transactions.required(()-> { oauth.updateRegistration(registration.revise(config,1,registration.updatedBy(),f.clock.instant()),registration.versionNo()); return null; });
            var tokens=new io.saasforge.credential.core.service.OAuthTokenService(pg.records,bindings,oauth,f.access,f.cipher,
                    new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(new JsonMapper()),
                    new io.saasforge.credential.adapter.oauth.JacksonOAuthTokenResponseCodec(new JsonMapper()),endpoint(f),io.saasforge.credential.testsupport.TestOAuthWorkers.authority(op -> {
                        var system=io.saasforge.security.SecurityContext.systemExecution(f.user().tenantContext(),f.user().appContext(),"native-test",op.nativeExecutionReference());
                        return new io.saasforge.credential.core.model.CredentialUseContext(system,op.consumer(),op.usePurpose(),op.resourceTarget(),op.requestDeadline(),op.nativeExecutionReference(),op.consumerVersion());
                    }),op -> f.queued.add(op.id()),new io.saasforge.credential.adapter.oauth.UnavailableOAuthAuthorizationOperations(),pg.transactions,f.ids::incrementAndGet,f.clock,f.tls);
            int before=calls.get();
            Long id=tokens.prepareOperation(f.use(),f.binding.id());
            tokens.dispatchAndRecord(f.scope, id, id, 1);
            assertThat(f.operationStates()).containsExactly("RETURNED");
            assertThat(form(receivedBody)).containsEntry("grant_type","refresh_token").containsEntry("refresh_token","refresh-initial");
            f.clock.advance(20);
            tokens.recover(f.scope,id);
            assertThat(f.currentRefreshToken()).isEqualTo("refresh-local");
            try(var lease=tokens.acquire(f.use(),f.binding.id())) { assertThat(lease.token()).isEqualTo("access-local"); lease.permit().consume(); }
            assertThat(calls.get()-before).isEqualTo(1);
            assertThat(f.returnedResponseCopies()).isZero();
        }
    }

    private BoundedOAuthTokenEndpoint endpoint(OAuthTestFixture f) {
        return new BoundedOAuthTokenEndpoint(new BoundedPinnedHttpTransport(ssl),(host,budget) -> List.of(InetAddress.getByName("127.0.0.1")),f.clock);
    }
    private OAuthTokenEndpointPort.Request request(OAuthTestFixture f,String host,String path,boolean privateNetwork,
            CredentialMaterial.ClientAuthentication mode,String secret,CredentialMaterial.SigningKey key) {
        Long operationId = f.prepare();
        var operation = f.oauth.operation(f.scope,operationId,false).orElseThrow().startExecution(operationId,1,f.clock.instant());
        var current = f.oauth.registration(f.scope,f.credentialId,false).orElseThrow().configuration();
        var config = new OAuthClientConfiguration(current.issuer(),"client:id",current.grantType(),mode,
                new OAuthClientConfiguration.Endpoints(null,URI.create("https://"+host+":"+server.getAddress().getPort()+path),null,null),
                current.allowedScopes(),Set.of(),new OAuthClientConfiguration.TokenPolicy(null,1,65536,null,privateNetwork,false),current.authorizationPolicy());
        return new OAuthTokenEndpointPort.Request(operation,config,new CredentialMaterial.OAuth2Client(mode,secret,key),null,null,null, null);
    }
    private static Map<String,String> form(String text) {
        var values = new LinkedHashMap<String,String>();
        for (String pair : text.split("&")) { String[] parts = pair.split("=",2); values.put(URLDecoder.decode(parts[0],StandardCharsets.UTF_8),URLDecoder.decode(parts[1],StandardCharsets.UTF_8)); }
        return values;
    }
}
