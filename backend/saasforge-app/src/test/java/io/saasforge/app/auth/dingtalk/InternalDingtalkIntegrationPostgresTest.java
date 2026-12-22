package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.application.SysUserLoginIssuanceService;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectoryPage;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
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
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@Import(InternalDingtalkIntegrationPostgresTest.Sources.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "saasforge.dingtalk.login.tenants[0].tenant-id=1",
    "saasforge.dingtalk.login.tenants[0].tenant-code=admin",
    "saasforge.dingtalk.login.tenants[0].login-entry-code=admin-dingtalk",
    "saasforge.dingtalk.login.tenants[0].url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=controlled&appid=synthetic-app#/login",
    "saasforge.dingtalk.login.tenants[0].source-code=employees",
    "saasforge.dingtalk.login.tenants[0].enterprise-namespace=company-a"
})
class InternalDingtalkIntegrationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl); properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }
    static final DirectorySourceKey A = new DirectorySourceKey("employees", "company-a"), B = new DirectorySourceKey("subsidiary", "company-b");
    static final AtomicBoolean DEPARTED = new AtomicBoolean();
    static final AppContext APP_A = new AppContext(1L, "platform", "Platform Console", 0L), APP_B = new AppContext(2L, "admin-b", "Admin B", 0L);
    static final AppClientContext CLIENT_A = new AppClientContext(APP_A, "platform-admin-web", RefreshClientType.ADMIN_WEB);
    @Autowired DirectorySyncApplicationService sync;
    @Autowired AsyncJobRepository jobs;
    @Autowired DingtalkLoginApplicationService login;
    @Autowired ExternalIdentityRepository identities;
    @Autowired IamUserRepository users;
    @Autowired RefreshSessionService sessions;
    @Autowired SysUserLoginIssuanceService issuer;
    @Autowired JdbcTemplate jdbc;
    @Test void importsTwoSourcesWithoutGrantsAndRequiresCurrentLocalAuthorityAfterControlledLogin() throws Exception {
        assertThat(jdbc.queryForObject("SHOW server_version", String.class)).startsWith("18");
        jdbc.update("INSERT INTO sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) VALUES(2,'admin-b','Admin B','BUSINESS','ACTIVE','{}',now(),now(),0)");
        jdbc.update("INSERT INTO sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) VALUES(2,'admin-b','Admin B','ADMIN','ACTIVE','SHARED_SCHEMA',now(),now())");
        jdbc.update("INSERT INTO sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version) VALUES(8001,2,'registered-b-web','Admin B Web','ADMIN_WEB','ACTIVE','[]','{}',now(),now(),0)");
        long members = count("sys_user_tenant"), roles = count("sys_user_role");
        var first = execute(APP_A, 1L, "employees", "first");
        var second = execute(APP_B, 2L, "subsidiary", "second");
        assertThat(first.counts().created()).isEqualTo(1); assertThat(second.counts().created()).isEqualTo(1);
        var a = identities.findByKey(1L, A, "-202").orElseThrow(); var b = identities.findByKey(2L, B, "-202").orElseThrow();
        assertThat(a.userId()).isNotEqualTo(b.userId()); assertThat(users.findById(a.userId()).orElseThrow().passwordHash()).isNull();
        assertThat(count("sys_user_tenant")).isEqualTo(members); assertThat(count("sys_user_role")).isEqualTo(roles);
        assertThatThrownBy(() -> login.exchange(CLIENT_A, code(), "v".repeat(43))).isInstanceOf(RuntimeException.class);
        assertThat(count("auth_refresh_session")).isZero();
        jdbc.update("INSERT INTO sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) VALUES(8101,?,1,'ACTIVE',now(),now())", a.userId());
        var other = new AppClientContext(APP_B, "registered-b-web", RefreshClientType.ADMIN_WEB);
        assertThatThrownBy(() -> issuer.complete(a.userId(), other, SessionAuthenticationOrigin.nativeAuthentication(), null)).isInstanceOf(RuntimeException.class);
        var issued = login.exchange(CLIENT_A, code(), "v".repeat(43));
        assertThat(issued.refreshSession().context().appId()).isEqualTo(1L); assertThat(issued.refreshSession().context().tenantId()).isEqualTo(1L);
        var session = sessions.requireActiveSession(issued.refreshSession().sessionId());
        assertThat(session.origin().externalIdentityId()).isEqualTo(a.identityId());
        DEPARTED.set(true); assertThat(execute(APP_A, 1L, "employees", "departure").counts().departed()).isEqualTo(1);
        assertThatThrownBy(() -> sessions.requireCurrentAuthority(session, APP_A)).isInstanceOf(RuntimeException.class);
        assertThat(users.findById(b.userId()).orElseThrow().status().name()).isEqualTo("ACTIVE");
        assertThat(identities.findByKey(2L, B, "-202").orElseThrow().status().name()).isEqualTo("ACTIVE");
    }
    private io.saasforge.iam.core.directory.DirectorySyncRun execute(AppContext app, Long tenantId, String source, String request) {
        var run = sync.startScheduled(app, new TenantContext(tenantId, "admin-" + tenantId, "ADMIN", "Admin", 0L), source, request, "test:controlled-sync:" + request);
        var job = jobs.findById(tenantId, app.appId(), run.jobId()).orElseThrow(); long version = job.versionNo(); job.markRunning(Instant.now());
        assertThat(jobs.updateIfVersionMatches(job, version)).isTrue();
        return sync.execute(new DirectorySyncExecution(run.runId(), run.jobId(), 1, app, tenantId, 1L));
    }
    private String code() throws Exception {
        String verifier = "v".repeat(43);
        var start = login.start(CLIENT_A, io.saasforge.common.crypto.Sha256Digests.bytes(verifier.getBytes(StandardCharsets.UTF_8)));
        URI callback = URI.create(query(start.authorizationUri(), "url"));
        String attempt = callback.getPath().substring(callback.getPath().lastIndexOf('/') + 1);
        String token = DingtalkSsoTokenDecoderTest.token("HS256", DingtalkSsoTokenDecoderTest.payload("-202", Instant.now().plusSeconds(300).getEpochSecond()));
        return query(login.callback(attempt, Map.of("access_token", token)), "code");
    }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private static String query(URI uri, String name) {
        return java.util.Arrays.stream(uri.getRawQuery().split("&")).map(pair -> pair.split("=", 2)).filter(pair -> pair[0].equals(name))
                .map(pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)).findFirst().orElseThrow();
    }
    @TestConfiguration(proxyBeanMethods = false) static class Sources {
        @Bean @org.springframework.context.annotation.Primary DirectorySourceRegistry controlledSources() {
            var definitions = List.of(new DirectorySourceDefinition(A, "员工", Set.of("platform"), 100), new DirectorySourceDefinition(B, "子公司", Set.of("admin-b"), 100));
            io.saasforge.iam.port.directory.UserDirectoryGateway gateway = (key, page, size) -> new DirectoryPage(page, size, 1,
                    List.of(new DirectoryUserSnapshot("-202", "ding-202", null, key.enterpriseNamespace(), null, null, null, key.equals(A) && DEPARTED.get())));
            return new ConfiguredDirectorySourceRegistry(definitions, Map.of(A, gateway, B, gateway));
        }
    }
}
