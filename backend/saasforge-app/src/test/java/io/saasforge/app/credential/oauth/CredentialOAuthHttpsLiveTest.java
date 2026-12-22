package io.saasforge.app.credential.oauth;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.UriQueryParameters;
import io.saasforge.credential.adapter.oauth.BoundedOAuthTokenEndpoint;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthClientRegistration;
import io.saasforge.credential.core.oauth.model.OAuthConnection;
import io.saasforge.credential.core.oauth.model.OAuthProofs;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthManagementService;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import io.saasforge.httpclient.adapter.http.PinnedHttpTransport;
import io.saasforge.httpclient.port.HttpDnsResolver;
import io.saasforge.httpclient.port.HttpTransport;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes=SaaSForgeApplication.class,webEnvironment=SpringBootTest.WebEnvironment.DEFINED_PORT,properties={
        "server.address=127.0.0.1","spring.main.keep-alive=false","saasforge.redis.enabled=false","saasforge.messaging.enabled=false",
        "saasforge.ai.enabled=false","saasforge.ocr.enabled=false","saasforge.scheduled-task.bootstrap-enabled=true"})
@Import(CredentialOAuthHttpsLiveTest.NativeHttps.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class CredentialOAuthHttpsLiveTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    static final ControlledHttpsIdentity IDENTITY=ControlledHttpsIdentity.create(List.of("console.saasforge.test","as.oauth.test"));
    static final int PORT=freePort();
    static final String ORIGIN="https://console.saasforge.test:"+PORT;
    static final String PASSWORD="Synthetic-"+UUID.randomUUID();
    static final JsonMapper JSON=new JsonMapper();
    static volatile java.util.concurrent.CountDownLatch preparing;
    static volatile java.util.concurrent.CountDownLatch releasePreparation;
    static final AtomicInteger TOKEN_CALLS=new AtomicInteger();
    static final AtomicInteger REVOKE_CALLS=new AtomicInteger();
    static final AtomicInteger RESOURCE_CALLS = new AtomicInteger();
    static final Map<String,String> CODES=new ConcurrentHashMap<>();
    static final OAuthLifecycleFixtureIssuer LIFECYCLE = new OAuthLifecycleFixtureIssuer();
    static final HttpsServer AS=authorizationServer();
    static final String ISSUER="https://as.oauth.test:"+AS.getAddress().getPort();
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.context.ApplicationContext beans;
    @Autowired CredentialManagementService credentials;
    @Autowired OAuthRepository oauth;
    @Autowired CredentialUnitOfWork transactions;
    @Autowired Clock clock;
    final HttpClient http=HttpClient.newBuilder().sslContext(IDENTITY.sslContext()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
    String token;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("server.port",()->PORT); registry.add("server.ssl.enabled",()->true);
        registry.add("server.ssl.key-store",()->IDENTITY.keyStorePath().toUri().toString()); registry.add("server.ssl.key-store-password",()->ControlledHttpsIdentity.PASSWORD);
        registry.add("spring.datasource.url",DATABASE::getJdbcUrl); registry.add("spring.datasource.username",DATABASE::getUsername); registry.add("spring.datasource.password",DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.enabled",()->true); registry.add("saasforge.bootstrap.admin.username",()->"admin");
        registry.add("saasforge.bootstrap.admin.password",()->PASSWORD); registry.add("saasforge.bootstrap.admin.execution-id",()->"oauth-https-live");
        registry.add("saasforge.credential.keyring.active-version",()->"v1"); registry.add("saasforge.credential.keyring.keys.v1",()->java.util.Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("saasforge.credential.oauth.public-origin",()->ORIGIN); registry.add("saasforge.credential.oauth.query-logging-sanitized",()->true);
    }
    @Test void realLoginCallbackNativeWorkerAndRemoteRevocationUseHttpsAndPostgres() throws Exception {
        Long scanner = requireUnifiedScanner();
        jdbc.update("UPDATE sys_app_client SET allowed_origins=cast(? AS jsonb) WHERE client_code='platform-admin-web'",JSON.writeValueAsString(List.of(ORIGIN)));
        token=data(request("POST","/api/v1/auth/login",Map.of("clientCode","platform-admin-web","account","admin","password",PASSWORD),null,200)).path("accessToken").asText();
        var claims=beans.getBean(io.saasforge.app.auth.token.AuthTokenService.class).parse(token);
        var user=beans.getBean(io.saasforge.iam.application.IamAuthenticationService.class).createSecurityContext(claims.principalId(),claims.tenantId(),
                beans.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(claims.appId())).withSessionId(claims.sessionId());
        Long connection=register(user,OAuthClientConfiguration.ResponseMode.QUERY);
        var started=request("POST","/api/v1/credential-oauth/connections/"+connection+"/authorizations",Map.of("versionNo","0","scopes",List.of("read"),"audiences",List.of()),null,200);
        String initial=started.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
        var start=data(started); var query=UriQueryParameters.singleValues(URI.create(start.path("authorizationUrl").asText()));
        String code=issueCode(query.get("code_challenge"));
        var callback=request("GET","/api/v1/credential-oauth/callback/"+registrationId(connection)+"?state="+query.get("state")+"&code="+code+"&iss="+encode(ISSUER),null,null,303);
        assertThat(TOKEN_CALLS).hasValue(0);
        String candidate=callback.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
        var complete=request("GET",URI.create(callback.headers().firstValue("Location").orElseThrow()).getPath(),null,initial+"; "+candidate,303);
        assertThat(complete.headers().firstValue("Location")).hasValue(ORIGIN+"/api/v1/credential-oauth/result");
        assertThat(complete.headers().allValues("Set-Cookie")).hasSize(2).allSatisfy(cookie->assertThat(cookie).contains("Secure","HttpOnly","SameSite=Lax","Path=/","Max-Age=0").doesNotContain("Domain"));
        awaitNativeJobs();
        assertThat(TOKEN_CALLS).hasValue(1);
        assertThat(jdbc.queryForObject("select status from oauth_connection where id=?",String.class,connection)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("select status from oauth_authorization_attempt where id=?",String.class,Long.valueOf(start.path("attemptId").asText()))).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select requested_by from oauth_token_operation where operation_kind='CODE_EXCHANGE'",Long.class)).isEqualTo(user.actor().actorId());
        assertThat(jdbc.queryForObject("select count(*) from oauth_authorization_attempt where callback_ciphertext is not null or verifier_ciphertext is not null",Integer.class)).isZero();
        String profileId = resourceProfile(connection);
        var protectedRequest = invokeProtectedResource(profileId);
        assertThat(protectedRequest.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(protectedRequest.path("resultPayload").path("statusCode").asInt()).isEqualTo(204);
        assertThat(protectedRequest.path("triggerMode").asText()).isEqualTo("THREAD");
        assertThat(protectedRequest.path("attempts").asInt()).isEqualTo(1);
        assertThat(RESOURCE_CALLS).hasValue(1);
        var startDelay = jdbc.queryForObject("""
                select extract(epoch from started_at-created_at) from async_job where job_id=?
                """, Double.class, Long.valueOf(protectedRequest.path("jobId").asText()));
        assertThat(startDelay).isNotNegative().isLessThan(10.0);

        long version=jdbc.queryForObject("select version_no from oauth_connection where id=?",Long.class,connection);
        var revoked=data(request("POST","/api/v1/credential-oauth/connections/"+connection+"/revoke",Map.of("versionNo",Long.toString(version),"requestRemote",true),null,200));
        assertThat(revoked.path("remoteStatus").asText()).isEqualTo("PREPARED"); awaitNativeJobs();
        assertThat(REVOKE_CALLS).hasValue(1);
        assertThat(jdbc.queryForObject("select status from oauth_connection where id=?",String.class,connection)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("select count(*) from oauth_token_operation where status<>'PUBLISHED'",Integer.class)).isZero();
        var revokedRequest = invokeProtectedResource(profileId);
        assertThat(revokedRequest.path("status").asText()).isEqualTo("FAILED");
        assertThat(RESOURCE_CALLS).hasValue(1);
        // Cancel through the real persisted Job service while endpoint preparation is physically blocked.
        Long cancelledConnection=register(user,OAuthClientConfiguration.ResponseMode.QUERY);
        var cancelledStart=request("POST","/api/v1/credential-oauth/connections/"+cancelledConnection+"/authorizations",Map.of("versionNo","0","scopes",List.of("read"),"audiences",List.of()),null,200);
        String cancelledCookie=cancelledStart.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
        var cancelledData=data(cancelledStart);
        var cancelledQuery=UriQueryParameters.singleValues(URI.create(cancelledData.path("authorizationUrl").asText()));
        String unconsumedCode=issueCode(cancelledQuery.get("code_challenge"));
        var cancelledCallback=request("GET","/api/v1/credential-oauth/callback/"+registrationId(cancelledConnection)+"?state="+cancelledQuery.get("state")+"&code="+unconsumedCode+"&iss="+encode(ISSUER),null,null,303);
        preparing=new java.util.concurrent.CountDownLatch(1); releasePreparation=new java.util.concurrent.CountDownLatch(1);
        try {
            String candidateCookie=cancelledCallback.headers().firstValue("Set-Cookie").orElseThrow().split(";",2)[0];
            request("GET",URI.create(cancelledCallback.headers().firstValue("Location").orElseThrow()).getPath(),null,cancelledCookie+"; "+candidateCookie,303);
            assertThat(preparing.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            Long operation=jdbc.queryForObject("select operation_id from oauth_authorization_attempt where id=?",Long.class,Long.valueOf(cancelledData.path("attemptId").asText()));
            Long jobId=jdbc.queryForObject("select execution_job_id from oauth_token_operation where id=?",Long.class,operation);
            var cancelled=beans.getBean(io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobCancellationService.class).cancel(user.tenantId(),user.appId(),jobId);
            assertThat(cancelled.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.RUNNING);
            assertThat(cancelled.cancellationRequestedAt()).isNotNull();
            releasePreparation.countDown(); awaitNativeJobs();
            assertThat(TOKEN_CALLS).hasValue(1);
            assertThat(CODES).containsKey(unconsumedCode);
            assertThat(jdbc.queryForObject("select status from oauth_token_operation where id=?",String.class,operation)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("select error_code from oauth_token_operation where id=?",String.class,operation)).isEqualTo("OAUTH_EXECUTION_DENIED");
            assertThat(jdbc.queryForObject("select count(*) from oauth_refresh_grant where connection_id=? and state='IN_FLIGHT'",Integer.class,cancelledConnection)).isZero();
        } finally { releasePreparation.countDown(); preparing=null; }
        int completedBeforeRecovery = completedScans(scanner);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(65)).untilAsserted(() ->
                assertThat(completedScans(scanner)).isGreaterThan(completedBeforeRecovery));
        assertThat(TOKEN_CALLS).hasValue(1);
        assertThat(REVOKE_CALLS).hasValue(1);
        var seeds = lifecycleSeeds(user);
        String ready=System.getProperty("saasforge.oauth.browser.ready");
        if(ready==null) {
            exerciseLifecycle(seeds, scanner);
        } else {
            Long queryConnection=register(user,OAuthClientConfiguration.ResponseMode.QUERY);
            Long formConnection=register(user,OAuthClientConfiguration.ResponseMode.FORM_POST);
            Path marker = Path.of(ready);
            Path completion = Path.of(ready + ".done");
            assertThat(completion).doesNotExist();
            Files.createFile(marker, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
            try {
                Files.writeString(marker, JSON.writeValueAsString(Map.ofEntries(
                        Map.entry("port", PORT), Map.entry("origin", ORIGIN), Map.entry("issuer", ISSUER),
                        Map.entry("account", "admin"), Map.entry("password", PASSWORD),
                        Map.entry("queryConnectionId", queryConnection.toString()),
                        Map.entry("formConnectionId", formConnection.toString()),
                        Map.entry("lifecycle", seeds), Map.entry("scannerId", scanner.toString()),
                        Map.entry("tokenTtlSeconds", OAuthLifecycleFixtureIssuer.TOKEN_TTL_SECONDS))));
                long deadline = System.nanoTime() + Duration.ofMinutes(15).toNanos();
                while (!Files.exists(completion) && System.nanoTime() < deadline) {
                    awaitNativeJobs();
                    Thread.sleep(100);
                }
                assertThat(completion).as("controlled browser acceptance complete").exists();
                awaitNativeJobs();
            } finally {
                Files.deleteIfExists(marker);
            }
        }
        verifyLifecycle(seeds, scanner);
    }

    private record LifecycleSeeds(String credentialId, String connectionId, Map<String, String> clients) { }

    private LifecycleSeeds lifecycleSeeds(SecurityContext user) {
        var scope = new CredentialScope(user.appId(), user.tenantId());
        var management = beans.getBean(OAuthManagementService.class);
        Long owner = lifecycleClient(user, scope, management, OAuthLifecycleFixtureIssuer.AUTHORIZATION_CLIENT, true);
        var connection = management.createConnection(user, scope, owner, "browser-lifecycle", Set.of("read"), Set.of(), null);
        var clientIds = new LinkedHashMap<String, String>();
        for (String client : List.of(OAuthLifecycleFixtureIssuer.BASIC_CLIENT, OAuthLifecycleFixtureIssuer.POST_CLIENT,
                OAuthLifecycleFixtureIssuer.JWT_CLIENT)) {
            clientIds.put(client, lifecycleClient(user, scope, management, client, false).toString());
        }
        return new LifecycleSeeds(owner.toString(), connection.id().toString(), Map.copyOf(clientIds));
    }

    private Long lifecycleClient(SecurityContext user, CredentialScope scope, OAuthManagementService management,
            String code, boolean authorizationCode) {
        var material = LIFECYCLE.credential(code);
        var root = credentials.create(user, new CreateCredentialCommand(scope, code, "Controlled OAuth client", material, null));
        management.saveRegistration(user, scope, root.id(), root.versionNo(), 0, id ->
                new OAuthClientConfiguration(URI.create(ISSUER), code, authorizationCode
                        ? OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE : OAuthClientConfiguration.GrantType.CLIENT_CREDENTIALS,
                        material.authentication(), new OAuthClientConfiguration.Endpoints(
                        authorizationCode ? URI.create(ISSUER + OAuthLifecycleFixtureIssuer.AUTHORIZE) : null,
                        URI.create(ISSUER + OAuthLifecycleFixtureIssuer.TOKEN),
                        authorizationCode ? URI.create(ISSUER + OAuthLifecycleFixtureIssuer.REVOKE) : null,
                        authorizationCode ? URI.create(ORIGIN + "/api/v1/credential-oauth/callback/" + id) : null),
                        Set.of("read"), Set.of(), new OAuthClientConfiguration.TokenPolicy(null, 10, 65536, null, true, false),
                        new OAuthClientConfiguration.AuthorizationPolicy(OAuthClientConfiguration.ResponseMode.QUERY,
                                authorizationCode, OAuthClientConfiguration.AudienceParameter.NONE, null, Map.of())));
        return root.id();
    }

    private void exerciseLifecycle(LifecycleSeeds seeds, Long scanner) throws Exception {
        var path = OAuthLifecycleFixtureIssuer.RESOURCE;
        for (var client : seeds.clients().entrySet()) {
            String profile = resourceProfile(client.getKey(), path, "OAUTH2_CLIENT_CREDENTIALS", client.getValue(), null);
            assertResourceSucceeded(invokeProtectedResource(profile, path));
        }

        String connection = seeds.connectionId();
        authorizeLifecycleConnection(connection);
        String profile = resourceProfile("browser-lifecycle", path, "OAUTH2_AUTHORIZATION_CODE", seeds.credentialId(), connection);
        assertResourceSucceeded(invokeProtectedResource(profile, path));
        Thread.sleep(Duration.ofSeconds(OAuthLifecycleFixtureIssuer.TOKEN_TTL_SECONDS + 1L));
        assertResourceSucceeded(invokeProtectedResource(profile, path));
        Thread.sleep(Duration.ofSeconds(OAuthLifecycleFixtureIssuer.TOKEN_TTL_SECONDS + 1L));

        assertThat(invokeProtectedResource(profile, path).path("status").asText()).isEqualTo("FAILED");
        assertThat(connectionStatus(connection)).isEqualTo("REAUTH_REQUIRED");
        int before = completedScans(scanner);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(65)).untilAsserted(() ->
                assertThat(completedScans(scanner)).isGreaterThan(before));
        assertThat(invokeProtectedResource(profile, path).path("status").asText()).isEqualTo("FAILED");
        assertThat(LIFECYCLE.refreshes()).isEqualTo(2);

        authorizeLifecycleConnection(connection);
        assertResourceSucceeded(invokeProtectedResource(profile, path));
        request("POST", "/api/v1/credential-oauth/connections/" + connection + "/revoke",
                Map.of("versionNo", connectionVersion(connection), "requestRemote", true), null, 200);
        awaitNativeJobs();
        assertThat(invokeProtectedResource(profile, path).path("status").asText()).isEqualTo("FAILED");
    }

    private void authorizeLifecycleConnection(String connection) throws Exception {
        var started = request("POST", "/api/v1/credential-oauth/connections/" + connection + "/authorizations",
                Map.of("versionNo", connectionVersion(connection), "scopes", List.of("read"), "audiences", List.of()), null, 200);
        String cookie = started.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        String url = data(started).path("authorizationUrl").asText();
        assertThat(url).startsWith(ISSUER + OAuthLifecycleFixtureIssuer.AUTHORIZE + "?");
        var as = http.send(HttpRequest.newBuilder(URI.create(url.replace("as.oauth.test", "127.0.0.1")))
                .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.discarding());
        assertThat(as.statusCode()).isEqualTo(303);
        var returned = URI.create(as.headers().firstValue("Location").orElseThrow());
        assertThat(returned.getRawAuthority()).isEqualTo(URI.create(ORIGIN).getRawAuthority());
        var callback = request("GET", returned.getRawPath() + "?" + returned.getRawQuery(), null, null, 303);
        String candidate = callback.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        var completion = URI.create(callback.headers().firstValue("Location").orElseThrow());
        request("GET", completion.getRawPath(), null, cookie + "; " + candidate, 303);
        awaitNativeJobs();
        assertThat(connectionStatus(connection)).isEqualTo("READY");
    }

    private String connectionVersion(String connection) {
        return jdbc.queryForObject("select version_no from oauth_connection where id=?", Long.class, Long.valueOf(connection)).toString();
    }

    private String connectionStatus(String connection) {
        return jdbc.queryForObject("select status from oauth_connection where id=?", String.class, Long.valueOf(connection));
    }

    private static void assertResourceSucceeded(JsonNode job) {
        assertThat(job.path("status").asText()).as("HTTP Job status (%s)", job.path("lastError").asText()).isEqualTo("SUCCEEDED");
        assertThat(job.path("resultPayload").path("statusCode").asInt()).isEqualTo(204);
        assertThat(job.path("triggerMode").asText()).isEqualTo("THREAD");
        assertThat(job.path("attempts").asInt()).isEqualTo(1);
    }

    private void verifyLifecycle(LifecycleSeeds seeds, Long scanner) {
        assertThat(seeds.clients().keySet()).allSatisfy(client -> assertThat(LIFECYCLE.clientCredentialCalls(client)).isEqualTo(1));
        assertThat(LIFECYCLE.exchanges()).isEqualTo(2);
        assertThat(LIFECYCLE.refreshes()).isEqualTo(2);
        assertThat(LIFECYCLE.revocations()).isEqualTo(1);
        assertThat(LIFECYCLE.resources()).isEqualTo(6);
        assertThat(connectionStatus(seeds.connectionId())).isEqualTo("REVOKED");
        long connection = Long.parseLong(seeds.connectionId());
        assertThat(jdbc.queryForList("""
                select operation_kind || ':' || status
                  from oauth_token_operation
                 where connection_id=?
                 order by created_at, id
                """, String.class, connection)).containsExactly(
                "CODE_EXCHANGE:PUBLISHED", "REFRESH:PUBLISHED", "REFRESH:UNKNOWN", "CODE_EXCHANGE:PUBLISHED", "REVOKE:PUBLISHED");
        assertThat(jdbc.queryForObject("""
                select count(*)
                  from oauth_token_operation op
                  join oauth_authorization_attempt attempt on attempt.connection_id=op.connection_id
                  join scheduled_task_trigger_record trigger on trigger.schedule_id=?
                 where op.connection_id=? and op.status='UNKNOWN' and op.error_code='OAUTH_RESULT_UNKNOWN'
                   and trigger.trigger_type='FIXED_DELAY' and trigger.status='SUCCEEDED'
                   and trigger.finished_at>=op.updated_at and trigger.finished_at<attempt.created_at
                """, Integer.class, scanner, connection)).isPositive();
        assertThat(jdbc.queryForObject("select count(*) from oauth_refresh_grant where connection_id=? and state='IN_FLIGHT'",
                Integer.class, connection)).isZero();
        var clientIds = seeds.clients().values().stream().map(Long::valueOf).toList();
        assertThat(jdbc.queryForList("""
                select op.status
                  from oauth_token_operation op
                 where op.credential_id in (?,?,?) and op.operation_kind='CLIENT_CREDENTIALS'
                """, String.class, clientIds.get(0), clientIds.get(1), clientIds.get(2)))
                .containsExactly("PUBLISHED", "PUBLISHED", "PUBLISHED");
        assertThat(jdbc.queryForObject("""
                select count(*)
                  from oauth_token_operation op
                  join async_job job on job.job_id=op.execution_job_id
                 where (op.connection_id=? or op.credential_id in (?,?,?))
                   and job.trigger_mode='THREAD' and job.attempts=1
                   and job.started_at>=job.created_at and job.started_at<job.created_at + interval '10 seconds'
                """, Integer.class, connection, clientIds.get(0), clientIds.get(1), clientIds.get(2))).isEqualTo(8);
    }

    private String resourceProfile(Long connection) throws Exception {
        Long credential = jdbc.queryForObject("select credential_id from oauth_connection where id=?", Long.class, connection);
        return resourceProfile("controlled-oauth-resource", "/resource", "OAUTH2_AUTHORIZATION_CODE", credential.toString(), connection.toString());
    }

    private String resourceProfile(String code, String path, String authType, String credential, String connection) throws Exception {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("profileCode", code);
        fields.put("profileName", "Controlled OAuth resource");
        fields.put("baseUrl", ISSUER);
        fields.put("allowedPathPatterns", List.of(path));
        fields.put("allowedMethods", Set.of("GET"));
        fields.put("allowedHeaderNames", Set.of());
        fields.put("allowPrivateNetwork", true);
        fields.put("authType", authType);
        fields.put("credentialId", credential);
        if (connection != null) fields.put("oauthConnectionId", connection);
        fields.put("scopes", Set.of("read"));
        fields.put("timeoutSeconds", 10);
        return data(request("POST", "/api/v1/http-endpoint-profiles", fields, null, 200)).path("id").asText();
    }

    private JsonNode invokeProtectedResource(String profileId) throws Exception {
        return invokeProtectedResource(profileId, "/resource");
    }

    private JsonNode invokeProtectedResource(String profileId, String path) throws Exception {
        var submitted = data(request("POST", "/api/v1/http-endpoint-profiles/" + profileId + "/async-invocations",
                Map.of("path", path, "method", "GET", "idempotencyKey", UUID.randomUUID().toString()), null, 200));
        String jobId = submitted.path("jobId").asText();
        return org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).until(
                () -> data(request("GET", "/api/v1/async-jobs/" + jobId, null, null, 200)),
                job -> Set.of("SUCCEEDED", "FAILED", "CANCELLED", "TIMEOUT").contains(job.path("status").asText()));
    }

    private Long requireUnifiedScanner() {
        var scanner = jdbc.queryForList("""
                select s.id
                  from scheduled_task_schedule s
                  join scheduled_task_definition d on d.id=s.definition_id
                 where d.task_code='async-job-due-job-scanner' and s.status='ENABLED'
                   and s.execution_scope='PLATFORM' and s.source_app_id is null
                   and s.execution_mode='DIRECT' and s.schedule_type='FIXED_DELAY' and s.fixed_delay_seconds=30
                """, Long.class);
        assertThat(scanner).as("one enabled, persisted PLATFORM scanner at 30 seconds").hasSize(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from scheduled_task_definition
                 where lower(task_code) like '%oauth%'
                """, Integer.class)).as("OAuth uses the unified scanner").isZero();
        return scanner.getFirst();
    }

    private int completedScans(Long scanner) {
        return jdbc.queryForObject("""
                select count(*) from scheduled_task_trigger_record
                 where schedule_id=? and execution_scope='PLATFORM' and trigger_type='FIXED_DELAY'
                   and status='SUCCEEDED' and finished_at is not null
                """, Integer.class, scanner);
    }

    private Long register(SecurityContext user,OAuthClientConfiguration.ResponseMode mode) {
        var scope=new CredentialScope(user.appId(),user.tenantId()); String suffix=UUID.randomUUID().toString();
        var root=credentials.create(user,new CreateCredentialCommand(scope,"oauth-"+suffix,"Synthetic OAuth",new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"synthetic-client-secret",null),null));
        Long registration=io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), connection=io.saasforge.common.id.MybatisPlusIdGenerator.nextId();
        var config=new OAuthClientConfiguration(URI.create(ISSUER),"synthetic-client",OAuthClientConfiguration.GrantType.AUTHORIZATION_CODE,CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,
                new OAuthClientConfiguration.Endpoints(URI.create(ISSUER+"/authorize"),URI.create(ISSUER+"/token"),URI.create(ISSUER+"/revoke"),URI.create(ORIGIN+"/api/v1/credential-oauth/callback/"+registration)),
                Set.of("read"),Set.of(),new OAuthClientConfiguration.TokenPolicy(null,10,65536,null,true,false),
                new OAuthClientConfiguration.AuthorizationPolicy(mode,true,OAuthClientConfiguration.AudienceParameter.NONE,null,Map.of()));
        var actor=MetadataMaintenanceActor.from(user);
        transactions.required(()->{oauth.insertRegistration(new OAuthClientRegistration(registration,scope,root.id(),config,1,0,actor,clock.instant(),actor,clock.instant()));
            oauth.insertConnection(new OAuthConnection(connection,scope,root.id(),registration,"synthetic-"+suffix,Set.of(),Set.of(),null,OAuthConnection.Status.PENDING_AUTHORIZATION,1,null,null,0,actor,clock.instant(),actor,clock.instant())); return null;});
        return connection;
    }
    private Long registrationId(Long connection) { return jdbc.queryForObject("select registration_id from oauth_connection where id=?",Long.class,connection); }
    private void awaitNativeJobs() {
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("select count(*) from oauth_token_operation where status in ('PREPARED','DISPATCHED','RETURNED')",Integer.class)).isZero());
    }
    private HttpResponse<String> request(String method,String path,Object body,String cookie,int expected) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("https://127.0.0.1:"+PORT+path)).timeout(Duration.ofSeconds(30)).header("Origin",ORIGIN);
        if(token!=null&&!path.contains("/callback/")&&!path.endsWith("/complete"))request.header("Authorization","Bearer "+token);
        if(cookie!=null)request.header("Cookie",cookie);
        if(body!=null)request.header("Content-Type","application/json");
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString()); assertThat(response.statusCode()).as(method+" "+path.split("\\?",2)[0]).isEqualTo(expected); return response;
    }
    private static JsonNode data(HttpResponse<String> response) { return JSON.readTree(response.body()).path("data"); }
    private static String issueCode(String challenge) { String code=OAuthProofs.random(); CODES.put(code,challenge); return code; }
    private static String encode(String value) { return java.net.URLEncoder.encode(value,StandardCharsets.UTF_8); }
    private static int freePort() { try(var socket=new ServerSocket(0)) { return socket.getLocalPort(); } catch(Exception error) { throw new IllegalStateException(error); } }
    private static HttpsServer authorizationServer() {
        try {
            var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0); server.setHttpsConfigurator(new HttpsConfigurator(IDENTITY.sslContext()));
            server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/authorize",exchange->{
                var q=UriQueryParameters.singleValues(exchange.getRequestURI()); String code=issueCode(q.get("code_challenge"));
                String issuer="https://as.oauth.test:"+server.getAddress().getPort();
                String fields="code="+code+"&state="+q.get("state")+"&iss="+encode(issuer);
                if("form_post".equals(q.get("response_mode"))) {
                    String html="<!doctype html><form method='post' action='"+q.get("redirect_uri")+"'><input type='hidden' name='code' value='"+code+"'><input type='hidden' name='state' value='"+q.get("state")+"'><input type='hidden' name='iss' value='"+issuer+"'><button>Continue</button></form>";
                    byte[] body=html.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","text/html; charset=utf-8");exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);
                } else { exchange.getResponseHeaders().set("Location",q.get("redirect_uri")+"?"+fields);exchange.sendResponseHeaders(303,-1); } exchange.close();
            });
            server.createContext("/token",exchange->{
                TOKEN_CALLS.incrementAndGet(); var form=UriQueryParameters.singleEncodedValues(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                String expected=CODES.remove(form.get("code"));
                boolean client=("Basic "+java.util.Base64.getEncoder().encodeToString("synthetic-client:synthetic-client-secret".getBytes(StandardCharsets.UTF_8))).equals(exchange.getRequestHeaders().getFirst("Authorization"));
                boolean valid=client&&expected!=null&&expected.equals(OAuthProofs.challenge(form.get("code_verifier")));
                byte[] body=(valid?"{\"access_token\":\"synthetic-access\",\"refresh_token\":\"synthetic-refresh\",\"token_type\":\"Bearer\",\"expires_in\":600}":"{\"error\":\"invalid_grant\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(valid?200:400,body.length);exchange.getResponseBody().write(body);exchange.close();
            });
            server.createContext("/revoke",exchange->{REVOKE_CALLS.incrementAndGet();exchange.getRequestBody().readAllBytes();exchange.sendResponseHeaders(200,-1);exchange.close();});
            server.createContext("/resource", exchange -> {
                RESOURCE_CALLS.incrementAndGet();
                boolean authorized = "GET".equals(exchange.getRequestMethod())
                        && "Bearer synthetic-access".equals(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.sendResponseHeaders(authorized ? 204 : 401, -1);
                exchange.close();
            });
            LIFECYCLE.register(server);
            server.start(); return server;
        } catch(Exception failure) { throw new IllegalStateException("CONTROLLED_AS_UNAVAILABLE",failure); }
    }
    @AfterAll static void cleanup() { AS.stop(0); IDENTITY.close(); }
    @TestConfiguration(proxyBeanMethods=false) static class NativeHttps {
        @Bean HttpDnsResolver controlledResourceDns() {
            return (host, budget) -> "as.oauth.test".equals(host)
                    ? List.of(InetAddress.getByName("127.0.0.1")) : List.of();
        }

        @Bean HttpTransport controlledResourceTransport(Clock clock) {
            return new PinnedHttpTransport(new BoundedPinnedHttpTransport(IDENTITY.sslContext()), clock);
        }

        @Bean OAuthTokenEndpointPort controlledNativeEndpoint(Clock clock) {
            var endpoint=new BoundedOAuthTokenEndpoint(new BoundedPinnedHttpTransport(IDENTITY.sslContext()),(host,budget)->List.of(InetAddress.getByName("127.0.0.1")),clock);
            return request -> {
                var gate=preparing;
                if(gate!=null) {
                    gate.countDown();
                    try { if(!releasePreparation.await(8,java.util.concurrent.TimeUnit.SECONDS)) throw new OAuthTokenEndpointPort.Failure(true); }
                    catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new OAuthTokenEndpointPort.Failure(true); }
                }
                return endpoint.prepare(request);
            };
        }
    }
}
