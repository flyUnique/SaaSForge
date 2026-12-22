package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.application.AdminLoginOutcome;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
    "saasforge.dingtalk.login.tenants[0].tenant-id=1", "saasforge.dingtalk.login.tenants[0].tenant-code=admin",
    "saasforge.dingtalk.login.tenants[0].login-entry-code=admin-dingtalk",
    "saasforge.dingtalk.login.tenants[0].url=https://sso.example.test/login-ding.html?url=https%3A%2F%2Fweb.example.test%2F&channel=controlled&appid=synthetic-app#/login",
    "saasforge.dingtalk.login.tenants[0].source-code=employees", "saasforge.dingtalk.login.tenants[0].enterprise-namespace=company-a"
})
@Testcontainers
@Import(DingtalkLoginFlowPostgresTest.SourceFixture.class)
class DingtalkLoginFlowPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl); properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }
    @Autowired DingtalkLoginApplicationService login;
    @Autowired IamUserRepository users;
    @Autowired ExternalIdentityRepository identities;
    @Autowired JdbcTemplate jdbc;
    private static final DirectorySourceKey KEY = new DirectorySourceKey("employees", "company-a");
    private static final AppClientContext CLIENT = new AppClientContext(new AppContext(1L, "platform", "Platform Console", 0L), "platform-admin-web", RefreshClientType.ADMIN_WEB);
    private static final String BROWSER_VERIFIER = "v".repeat(43);
    @Test void consumesExchangeCodeExactlyOnceAndRejectsChangedAuthorityWithoutTenantDefaults() throws Exception {
        var now = Instant.now(); var actor = MetadataMaintenanceActor.system("test:dingtalk-flow-fixture");
        users.insert(new IamUser(5001L, IamUserType.INTERNAL, "existing-account", null, null, "synthetic-native-hash", "Local user",
                IamUserStatus.ACTIVE, false, null, now, now, actor, actor, 0L));
        var observed = IamExternalIdentity.observed(6001L, 1L, KEY, snapshot(false), null, null, actor, now); identities.insert(observed);
        var bound = observed.bind(5001L, new MetadataMaintenanceActor(PrincipalType.SYS_USER, 1L, null), now);
        assertThat(identities.update(bound, 0L)).isTrue();
        long memberships = count("sys_user_tenant"), roles = count("sys_user_role"), sessionsBefore = count("auth_refresh_session");
        String firstCode = scanAndCallback();
        assertThatThrownBy(() -> login.exchange(CLIENT, firstCode, BROWSER_VERIFIER)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(count("auth_refresh_session")).isEqualTo(sessionsBefore);
        assertThat(count("sys_user_tenant")).isEqualTo(memberships); assertThat(count("sys_user_role")).isEqualTo(roles);
        assertThatThrownBy(() -> login.exchange(CLIENT, firstCode, BROWSER_VERIFIER)).isInstanceOf(RuntimeException.class);
        jdbc.update("INSERT INTO sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) VALUES (7001,5001,1,'ACTIVE',now(),now())");
        String code = scanAndCallback();
        var otherClient = new AppClientContext(new AppContext(2L, "other-app", "Other App", 0L), "other-web", RefreshClientType.ADMIN_WEB);
        assertThatThrownBy(() -> login.exchange(otherClient, code, BROWSER_VERIFIER)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> login.exchange(CLIENT, code, "x".repeat(43))).isInstanceOf(RuntimeException.class);
        try (var workers = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> exchange = () -> {
                try { return login.exchange(CLIENT, code, BROWSER_VERIFIER).status() == AdminLoginOutcome.Status.AUTHENTICATED; }
                catch (RuntimeException rejected) { return false; }
            };
            var results = workers.invokeAll(List.of(exchange, exchange));
            long successfulExchanges = results.stream().filter(result -> { try { return result.get(); } catch (Exception failure) { throw new AssertionError(failure); } }).count();
            assertThat(successfulExchanges).isEqualTo(1);
        }
        assertThat(count("auth_refresh_session") - sessionsBefore).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_external_login_attempt WHERE status='CONSUMED'", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_refresh_session WHERE authentication_origin='EXTERNAL_IDENTITY' AND authentication_version=1", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM auth_refresh_session WHERE authentication_origin='EXTERNAL_IDENTITY' AND authentication_version=1", Long.class))
                .isEqualTo(1L);
        String stoppedCode = scanAndCallback();
        var inactive = bound.synchronize(snapshot(true), null, actor, Instant.now());
        assertThat(identities.update(inactive, bound.versionNo())).isTrue();
        assertThatThrownBy(() -> login.exchange(CLIENT, stoppedCode, BROWSER_VERIFIER)).isInstanceOf(RuntimeException.class);
        assertThat(count("auth_refresh_session") - sessionsBefore).isEqualTo(1);
        assertThat(users.findById(5001L).orElseThrow().passwordHash()).isEqualTo("synthetic-native-hash");
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name='auth_external_login_attempt'", String.class))
                .doesNotContain("access_token", "exchange_code", "verifier");
    }
    private String scanAndCallback() throws Exception {
        var challenge = io.saasforge.common.crypto.Sha256Digests.bytes(BROWSER_VERIFIER.getBytes(StandardCharsets.UTF_8));
        var started = login.start(CLIENT, challenge);
        assertThat(started.authorizationUri().getFragment()).isEqualTo("/login");
        URI callback = URI.create(query(started.authorizationUri(), "url"));
        assertThat(callback.getPath()).startsWith("/api/v1/auth/external/dingtalk/callback/");
        String attempt = callback.getPath().substring(callback.getPath().lastIndexOf('/') + 1);
        String token = DingtalkSsoTokenDecoderTest.token("HS256", DingtalkSsoTokenDecoderTest.payload("-101", Instant.now().plusSeconds(300).getEpochSecond()));
        var redirect = login.callback(attempt, Map.of("access_token", token));
        assertThat(redirect.getPath()).isEqualTo("/login/external/dingtalk/callback");
        assertThat(redirect.getQuery()).startsWith("code=").doesNotContain("access_token");
        assertThatThrownBy(() -> login.callback(attempt, Map.of("access_token", token))).isInstanceOf(RuntimeException.class);
        return query(redirect, "code");
    }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private static String query(URI uri, String key) {
        return java.util.Arrays.stream(uri.getRawQuery().split("&")).map(value -> value.split("=", 2)).filter(pair -> pair[0].equals(key))
                .map(pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)).findFirst().orElseThrow();
    }
    private static DirectoryUserSnapshot snapshot(boolean fired) { return new DirectoryUserSnapshot("-101", "ding-a", null, "Source user", null, null, null, fired); }
    @TestConfiguration(proxyBeanMethods = false)
    static class SourceFixture {
        @Bean @org.springframework.context.annotation.Primary DirectorySourceRegistry controlledDirectorySourceRegistry() {
            return new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(KEY, "员工", Set.of("platform"), 100)),
                    Map.of(KEY, (source, page, size) -> { throw new AssertionError("Login must not call the directory"); }));
        }
    }
}
