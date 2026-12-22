package io.saasforge.app.auth;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.iam.adapter.persistence.mybatis.apikey.IamApiKeyEntityConverter;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.port.IamApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Real HTTP, production authentication and MyBatis on fresh PostgreSQL; instrumentation stores templates only. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.ai.enabled=false", "saasforge.ocr.enabled=false", "saasforge.sandbox.enabled=false",
                "saasforge.payment.wechat.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
                "spring.main.keep-alive=false", "logging.file.name=/tmp/saasforge-http-sql-probe-app.log"
        })
@Import(HttpAuthenticationSqlIntegrationTest.ProbeConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class HttpAuthenticationSqlIntegrationTest {
    private static final String PASSWORD = "sql-probe-synthetic-password";
    private static final ThreadLocal<String> LABEL = new ThreadLocal<>();
    private static final Map<String, List<String>> SQL = new ConcurrentHashMap<>();
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("saasforge_http_sql_probe");
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Map<String, Object>> results = new ArrayList<>();
    private String resultsFile = "target/http-auth-sql-results.json";
    @Autowired private io.saasforge.verification.application.VerificationProperties verificationProperties;
    @Autowired private io.saasforge.verification.port.VerificationRepository verificationRepository;
    @Autowired private java.time.Clock clock;
    @Autowired private IamApiKeyRepository apiKeys;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private io.saasforge.app.auth.application.SysUserLoginIssuanceService issuer;
    @Autowired private io.saasforge.iam.port.directory.ExternalIdentityRepository externalIdentities;

    private static final io.saasforge.iam.core.directory.DirectorySourceKey EXTERNAL_SOURCE =
            new io.saasforge.iam.core.directory.DirectorySourceKey("sql-employees", "synthetic-company");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.verification.code-secret", () -> "sql-probe-verification-secret-at-least-32-bytes");
        registry.add("saasforge.verification.grant.secret", () -> "sql-probe-grant-secret-at-least-32-bytes");
        registry.add("saasforge.auth.token-secret", () -> "sql-probe-auth-token-secret-at-least-32-bytes");
        registry.add("saasforge.bootstrap.admin.enabled", () -> "true");
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "http-sql-probe-private-db");
    }

    @AfterAll
    static void closeBeforeContainer(@Autowired ConfigurableApplicationContext context) {
        new TestContextManager(HttpAuthenticationSqlIntegrationTest.class).getTestContext()
                .markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Test
    void servesCurrentAuthorizationWithBoundedSqlRegardlessOfTenantCount() throws Exception {
        String admin = login("admin");
        probe("admin-me-first", "GET", "/api/v1/auth/me", admin, 200);
        probe("admin-me-repeat", "GET", "/api/v1/auth/me", admin, 200);
        probe("admin-role-list", "GET", "/api/v1/iam/roles", admin, 200);
        var created = send("POST", "/api/v1/iam/users", admin, null, json.writeValueAsString(Map.of(
                "userType", "INTERNAL", "username", "sql-probe-reader", "password", PASSWORD,
                "displayName", "SQL probe reader")));
        assertThat(created.statusCode()).isEqualTo(200);
        long userId = Long.parseLong(json.readTree(created.body()).path("data").path("userId").asText());
        String reader = login("sql-probe-reader");
        probe("no-role-me", "GET", "/api/v1/auth/me", reader, 200);
        probe("no-role-forbidden-list", "GET", "/api/v1/iam/roles", reader, 403);
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(710001,1,'SQL_PROBE_READER','SQL probe reader','INTERNAL','ACTIVE',now(),now())");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(710002,1,?,710001,now())", userId);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 710003,1,710001,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='iam:role:read'");
        jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) values(710004,1,'iam:role','ALL',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select 710005,1,710001,id,now() from sys_data_scope where tenant_id=1 and resource_code='iam:role' and scope_type='ALL'");
        probe("reader-me-first", "GET", "/api/v1/auth/me", reader, 200);
        probe("reader-me-repeat", "GET", "/api/v1/auth/me", reader, 200);
        probe("reader-role-list", "GET", "/api/v1/iam/roles", reader, 200);
        for (long tenantId : List.of(710010L, 710020L)) {
            jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(?,?,'SQL probe tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())", tenantId, "sql-probe-" + tenantId);
            jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(?,?,1,'ACTIVE',now(),now(),now())", tenantId + 1, tenantId);
            jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now())", tenantId + 2, userId, tenantId);
        }
        probe("reader-three-tenants-me", "GET", "/api/v1/auth/me", reader, 200);
        probe("reader-three-tenants-list", "GET", "/api/v1/iam/roles", reader, 200);
        probe("anonymous-role-list", "GET", "/api/v1/iam/roles", null, 401);
        probe("options-role-list", "OPTIONS", "/api/v1/iam/roles", null, 200);
        probe("anonymous-bootstrap", "GET", "/api/v1/auth/bootstrap?clientCode=platform-admin-web", null, 200);
        probe("invalid-bearer", "GET", "/api/v1/auth/me", "invalid-login-token", 401);
        Files.writeString(Path.of(resultsFile), json.writerWithDefaultPrettyPrinter().writeValueAsString(results));
        Map<String, Integer> budgets = Map.ofEntries(
                Map.entry("admin-me-first", 5), Map.entry("admin-me-repeat", 5), Map.entry("admin-role-list", 6),
                Map.entry("no-role-me", 5), Map.entry("no-role-forbidden-list", 6),
                Map.entry("reader-me-first", 5), Map.entry("reader-me-repeat", 5), Map.entry("reader-role-list", 7),
                Map.entry("reader-three-tenants-me", 5), Map.entry("reader-three-tenants-list", 7));
        for (var result : results) {
            String label = (String) result.get("label");
            if (budgets.containsKey(label)) {
                assertThat(result.get("count")).as(label).isEqualTo(budgets.get(label));
                assertThat(result.get("sql").toString()).doesNotContain("verification_grant");
            }
        }
    }

    @Test
    void rechecksRevocationPermissionsAndScopesAcrossAppsAndTenants() throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/iam/users", admin, null, json.writeValueAsString(Map.of(
                "userType", "INTERNAL", "username", "sql-security-reader", "password", PASSWORD,
                "displayName", "SQL security reader")));
        assertThat(created.statusCode()).isEqualTo(200);
        long userId = Long.parseLong(json.readTree(created.body()).path("data").path("userId").asText());
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(720001,1,'SQL_SECURITY_READER','SQL security reader','INTERNAL','ACTIVE',now(),now())");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(720002,1,?,720001,now())", userId);
        jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) values(720004,1,'iam:role','ALL',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select 720005,1,720001,id,now() from sys_data_scope where tenant_id=1 and resource_code='iam:role' and scope_type='ALL'");
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at) values(720100,'sql-security-b','SQL security B','BUSINESS','ACTIVE',now(),now())");
        jdbc.update("insert into sys_app_client(id,app_id,client_code,client_name,client_type,status) values(720101,720100,'sql-security-web-b','SQL security web B','ADMIN_WEB','ACTIVE')");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(720102,1,720100,'ACTIVE',now(),now(),now())");
        insertPermission(720110, 1L);
        insertPermission(720111, 720100L);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(720003,1,720001,720110,now())");
        var loginA = loginData("sql-security-reader", "platform-admin-web");
        var loginB = loginData("sql-security-reader", "sql-security-web-b");
        String tokenA = loginA.path("accessToken").asText();
        String tokenB = loginB.path("accessToken").asText();
        List<Map<String, Object>> checks = new ArrayList<>();
        check(checks, "app-a-private-grant", tokenA, 200);
        check(checks, "app-b-cannot-use-app-a-grant", tokenB, 403);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(720006,1,720001,720111,now())");
        check(checks, "app-b-own-grant", tokenB, 200);
        jdbc.update("delete from sys_role_permission where id=720003");
        check(checks, "app-a-revoked-on-same-token", tokenA, 403);
        check(checks, "app-b-grant-preserved", tokenB, 200);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) values(720003,1,720001,720110,now())");
        // A disabled more-specific definition must still deny an otherwise granted GLOBAL action.
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 720007,1,720001,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='iam:role:read'");
        permissionStatus(720110, "DISABLED");
        check(checks, "disabled-app-action-does-not-fall-back-global", tokenA, 403);
        check(checks, "other-app-action-unaffected", tokenB, 200);
        permissionStatus(720110, "ACTIVE");
        jdbc.update("delete from sys_role_permission where id=720007");
        jdbc.update("delete from sys_role_data_scope where id=720005");
        check(checks, "data-scope-revoked", tokenA, 403);
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select 720005,1,720001,id,now() from sys_data_scope where tenant_id=1 and resource_code='iam:role' and scope_type='ALL'");
        jdbc.update("update sys_role set status='DISABLED' where id=720001");
        check(checks, "role-disabled", tokenA, 403);
        jdbc.update("update sys_role set status='ACTIVE' where id=720001");
        jdbc.update("update sys_user set status='DISABLED',version_no=version_no+1,updated_at=now(),updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:http-auth-sql' where id=?", userId);
        check(checks, "user-disabled", tokenA, 403);
        jdbc.update("update sys_user set status='ACTIVE',version_no=version_no+1,updated_at=now(),updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:http-auth-sql' where id=?", userId);
        jdbc.update("update sys_user_tenant set status='DISABLED' where user_id=? and tenant_id=1", userId);
        check(checks, "membership-disabled", tokenA, 403);
        jdbc.update("update sys_user_tenant set status='ACTIVE' where user_id=? and tenant_id=1", userId);
        jdbc.update("update sys_tenant set status='DISABLED' where id=1");
        check(checks, "tenant-disabled", tokenA, 403);
        jdbc.update("update sys_tenant set status='ACTIVE' where id=1");
        jdbc.update("update sys_tenant_app set status='DISABLED',disabled_at=now() where tenant_id=1 and app_id=1");
        check(checks, "app-a-tenant-grant-disabled", tokenA, 403);
        check(checks, "app-b-tenant-grant-preserved", tokenB, 200);
        jdbc.update("update sys_tenant_app set status='ACTIVE',disabled_at=null where tenant_id=1 and app_id=1");
        try {
            jdbc.update("update sys_app set status='DISABLED' where id=1");
            check(checks, "global-app-a-disabled-native-bearer", tokenA, 403);
            check(checks, "global-app-a-disabled-super-admin-bearer", admin, 403);
            check(checks, "global-app-b-still-active", tokenB, 200);
        } finally {
            jdbc.update("update sys_app set status='ACTIVE' where id=1");
        }
        check(checks, "global-app-a-reenabled-same-token", tokenA, 200);
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(720010,'sql-security-tenant','SQL security tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(720011,720010,1,'ACTIVE',now(),now(),now())");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(720012,?,720010,'ACTIVE',now(),now())", userId);
        var selection = loginData("sql-security-reader", "platform-admin-web");
        assertThat(selection.path("status").asText()).isEqualTo("TENANT_SELECTION_REQUIRED");
        assertThat(selection.path("tenants").size()).isEqualTo(2);
        var rejected = send("POST", "/api/v1/auth/tenant-selection", null, null, json.writeValueAsString(Map.of(
                "clientCode", "sql-security-web-b", "selectionToken", selection.path("selectionToken").asText(), "tenantId", "720010")));
        assertThat(rejected.statusCode()).isEqualTo(401);
        var selected = send("POST", "/api/v1/auth/tenant-selection", null, null, json.writeValueAsString(Map.of(
                "clientCode", "platform-admin-web", "selectionToken", selection.path("selectionToken").asText(), "tenantId", "720010")));
        assertThat(selected.statusCode()).isEqualTo(200);
        String tenant2Token = json.readTree(selected.body()).path("data").path("accessToken").asText();
        check(checks, "tenant-two-cannot-use-tenant-one-role", tenant2Token, 403);
        var bSwitch = send("PUT", "/api/v1/auth/tenant", tokenB, null, "{\"tenantId\":\"720010\"}");
        assertThat(bSwitch.statusCode()).isEqualTo(403);
        var switched = send("PUT", "/api/v1/auth/tenant", tokenA, null, "{\"tenantId\":\"720010\"}");
        assertThat(switched.statusCode()).isEqualTo(200);
        check(checks, "old-session-revoked-after-switch", tokenA, 401);
        String switchedToken = json.readTree(switched.body()).path("data").path("accessToken").asText();
        check(checks, "switched-session-still-tenant-isolated", switchedToken, 403);
        var available = send("GET", "/api/v1/auth/tenants", switchedToken, null, null);
        assertThat(available.statusCode()).isEqualTo(200);
        assertThat(json.readTree(available.body()).path("data").size()).isEqualTo(2);
        var switchedBack = send("PUT", "/api/v1/auth/tenant", switchedToken, null, "{\"tenantId\":\"1\"}");
        assertThat(switchedBack.statusCode()).isEqualTo(200);
        check(checks, "ordinary-tenant-can-switch-back", json.readTree(switchedBack.body()).path("data").path("accessToken").asText(), 200);
        check(checks, "old-ordinary-tenant-token-rejected-after-switch-back", switchedToken, 401);
        var refreshed = send("POST", "/api/v1/auth/refresh", null, null, json.writeValueAsString(Map.of(
                "clientCode", "sql-security-web-b", "refreshToken", loginB.path("refreshToken").asText())));
        assertThat(refreshed.statusCode()).isEqualTo(200);
        var refreshedData = json.readTree(refreshed.body()).path("data");
        String freshToken = refreshedData.path("accessToken").asText();
        check(checks, "refresh-keeps-current-app-authorization", freshToken, 200);
        String invalid = freshToken.substring(0, freshToken.lastIndexOf('.') + 1) + "invalid-signature";
        check(checks, "invalid-signature-rejected", invalid, 401);
        var spoofed = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/me?appId=1&tenantId=720010"))
                .header("Authorization", "Bearer " + freshToken).header("X-App-Id", "1").header("X-Tenant-Id", "720010").GET().build();
        var scoped = http.send(spoofed, HttpResponse.BodyHandlers.ofString());
        assertThat(scoped.statusCode()).isEqualTo(200);
        assertThat(json.readTree(scoped.body()).path("data").path("app").path("appId").asText()).isEqualTo("720100");
        assertThat(json.readTree(scoped.body()).path("data").path("tenant").path("tenantId").asText()).isEqualTo("1");
        var logout = send("POST", "/api/v1/auth/logout", null, null, json.writeValueAsString(Map.of(
                "clientCode", "sql-security-web-b", "refreshToken", refreshedData.path("refreshToken").asText())));
        assertThat(logout.statusCode()).isEqualTo(200);
        check(checks, "logout-revokes-existing-access-token", freshToken, 401);
        Files.writeString(Path.of("target/http-auth-security-results.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(checks));
    }

    @Test
    void appliesCurrentUserDataScopesToOrdinaryApiKeys() throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/iam/users", admin, null, json.writeValueAsString(Map.of(
                "userType", "INTERNAL", "username", "sql-api-key-reader", "password", PASSWORD,
                "displayName", "SQL API Key reader")));
        assertThat(created.statusCode()).isEqualTo(200);
        long userId = Long.parseLong(json.readTree(created.body()).path("data").path("userId").asText());
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(740001,1,'SQL_API_KEY_READER','SQL API Key reader','INTERNAL','ACTIVE',now(),now())");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(740002,1,?,740001,now())", userId);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 740003,1,740001,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='iam:api-key:self-create'");
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 740004,1,740001,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='metadata-release:receiver:receive'");
        for (var entry : Map.of(740005L, "iam", 740006L, "metadata-release:receiver").entrySet()) {
            jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) values(?,1,?,'ALL',now(),now()) on conflict do nothing", entry.getKey(), entry.getValue());
            jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select ?,1,740001,id,now() from sys_data_scope where tenant_id=1 and resource_code=? and scope_type='ALL'", entry.getKey() + 10, entry.getValue());
        }
        String reader = login("sql-api-key-reader");
        var createdKey = send("POST", "/api/v1/security/api-keys", reader, null, json.writeValueAsString(Map.of(
                "keyName", "SQL probe", "keyType", "SHORT_TERM", "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(createdKey.statusCode()).isEqualTo(200);
        String key = json.readTree(createdKey.body()).path("data").path("rawApiKey").asText();
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(740010,'sql-key-other-tenant','Other Key tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(740011,740010,1,'ACTIVE',now(),now(),now())");
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(740012,?,740010,'ACTIVE',now(),now())", userId);
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) values(740100,'sql-key-b','Key App B','BUSINESS','ACTIVE','{}',now(),now(),0)");
        jdbc.update("insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version) values(740101,740100,'sql-key-web-b','Key Web B','BUSINESS_WEB','ACTIVE','[]','{}',now(),now(),0)");
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(740102,1,740100,'ACTIVE',now(),now(),now())");
        String readerB = loginData("sql-api-key-reader", "sql-key-web-b").path("accessToken").asText();
        var createdKeyB = send("POST", "/api/v1/security/api-keys", readerB, null, json.writeValueAsString(Map.of(
                "keyName", "App B SQL probe", "keyType", "SHORT_TERM", "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(createdKeyB.statusCode()).isEqualTo(200);
        String keyB = json.readTree(createdKeyB.body()).path("data").path("rawApiKey").asText();
        assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(200);
        probeApiKey("api-key-active", "/api/v1/metadata-releases/receiver/identity", key, 200);
        probeApiKey("api-key-me", "/api/v1/auth/me", key, 200);
        try {
            jdbc.update("update sys_tenant_app set status='DISABLED',disabled_at=now() where tenant_id=1 and app_id=1");
            assertThat(send("GET", "/api/v1/auth/me", reader, null, null).statusCode()).isEqualTo(403);
            assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(401);
            assertThat(apiKeyIdentity(keyB).statusCode()).isEqualTo(200);
        } finally {
            jdbc.update("update sys_tenant_app set status='ACTIVE',disabled_at=null where tenant_id=1 and app_id=1");
        }
        assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(200);
        try {
            jdbc.update("update sys_app set status='DISABLED' where id=1");
            assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(401);
            var unaffected = apiKeyIdentity(keyB);
            assertThat(unaffected.statusCode()).isEqualTo(200);
            assertThat(json.readTree(unaffected.body()).path("data").path("targetAppCode").asText()).isEqualTo("sql-key-b");
        } finally {
            jdbc.update("update sys_app set status='ACTIVE' where id=1");
        }
        probeApiKey("api-key-bearer-only", "/api/v1/iam/roles", key, 403);
        jdbc.update("delete from sys_role_data_scope where id=740016");
        assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(403);
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select 740016,1,740001,id,now() from sys_data_scope where tenant_id=1 and resource_code='metadata-release:receiver' and scope_type='ALL'");
        assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(200);
        jdbc.update("delete from sys_role_permission where id=740004");
        assertThat(apiKeyIdentity(key).statusCode()).isEqualTo(403);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 740004,1,740001,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='metadata-release:receiver:receive'");
        var response = apiKeyIdentity(key);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("data").path("targetAppCode").asText()).isEqualTo("platform");
    }

    private HttpResponse<String> apiKeyIdentity(String key) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/metadata-releases/receiver/identity"))
                .header("X-Api-Key", key).header("X-App-Id", "740100").header("X-Tenant-Id", "740010")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void rejectsApiKeysBeforeLoadingAuthorizationOrRecordingUseAtBearerOnlyEndpoints() throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/security/api-keys", admin, null, json.writeValueAsString(Map.of(
                "keyName", "Endpoint admission probe", "keyType", "SHORT_TERM",
                "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(created.statusCode()).isEqualTo(200);
        var data = json.readTree(created.body()).path("data");
        String key = data.path("rawApiKey").asText();
        probeApiKey("api-key-bearer-only", "/api/v1/iam/roles", key, 403);
        assertThat(jdbc.queryForObject("select last_used_at from sys_api_key where id=?", Object.class,
                Long.parseLong(data.path("apiKey").path("apiKeyId").asText()))).isNull();
        probeApiKey("api-key-public-bearer-only", "/api/v1/auth/bootstrap?clientCode=platform-admin-web", key, 403);
        var invalid = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/iam/roles"))
                .header("X-Api-Key", "unknown-api-key").header("X-Sql-Probe", "api-key-unknown-bearer-only")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(invalid.statusCode()).isEqualTo(403);
        assertThat(SQL.get("api-key-unknown-bearer-only")).isEmpty();
    }

    private void probeApiKey(String label, String path, String key, int expectedStatus) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", "ApiKey " + key).header("X-Sql-Probe", label).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        var statements = List.copyOf(SQL.getOrDefault(label, List.of()));
        results.add(Map.of("label", label, "status", response.statusCode(), "count", statements.size(), "sql", statements));
        Files.writeString(Path.of("target/http-auth-" + label + "-sql-results.json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(results));
        assertThat(response.statusCode()).as(label).isEqualTo(expectedStatus);
        if (label.equals("api-key-bearer-only")) assertThat(statements).isEmpty();
        if (label.equals("api-key-active") || label.equals("api-key-me")) {
            int reads = label.equals("api-key-active") ? 9 : 8;
            assertThat(statements.stream().filter(sql -> sql.startsWith("SELECT") || sql.startsWith("select")).count())
                    .isEqualTo(reads);
            assertThat(statements.stream().filter(sql -> sql.startsWith("update") || sql.startsWith("UPDATE")).count())
                    .isEqualTo(1);
            assertThat(statements).hasSize(reads + 1);
        }
    }

    @ParameterizedTest
    @CsvSource({"760100,1", "1,760200"})
    void rejectsAuthenticationObservationWritesOutsideTheKeyAppOrTenant(Long appId, Long tenantId) throws Exception {
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at) values(760100,'observation-b','Observation App B','BUSINESS','ACTIVE',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(760200,'observation-tenant','Observation tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing");
        IamApiKey original = createObservationKey("scope-" + appId + "-" + tenantId);
        var converter = new IamApiKeyEntityConverter();
        var entity = converter.toEntity(original);
        entity.setAppId(appId);
        entity.setTenantId(tenantId);
        var outside = converter.toDomain(entity, original.permissionCodes());
        var at = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        assertThat(apiKeys.recordSuccessfulUse(outside.withSuccessfulUse(at, "127.0.0.1"))).isFalse();
        apiKeys.recordFailedUse(outside.withFailedUse(at, null, "outside scope"));
        assertThat(jdbc.queryForObject("select last_used_at from sys_api_key where id=?", Object.class, original.apiKeyId()))
                .isNull();
        assertThat(jdbc.queryForObject("select last_failed_at from sys_api_key where id=?", Object.class, original.apiKeyId()))
                .isNull();
        jdbc.update("update sys_api_key set expires_at=now()-interval '1 second' where id=?", original.apiKeyId());
        apiKeys.markExpired(outside.withStatus(IamApiKeyStatus.EXPIRED, clock.instant(), null));
        assertThat(jdbc.queryForObject("select status from sys_api_key where id=?", String.class, original.apiKeyId()))
                .isEqualTo("ACTIVE");
    }

    @ParameterizedTest
    @CsvSource({"760100,1", "1,760200"})
    void rejectsMaintenanceLockReadsOutsideTheKeyAppOrTenant(Long appId, Long tenantId) throws Exception {
        jdbc.update("insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at) values(760100,'observation-b','Observation App B','BUSINESS','ACTIVE',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) values(760200,'observation-tenant','Observation tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing");
        var key = createObservationKey("maintenance scope-" + appId + "-" + tenantId);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            assertThat(apiKeys.findByIdForUpdate(appId, tenantId, key.apiKeyId())).isEmpty();
            assertThat(apiKeys.findByIdForUpdate(1L, 1L, key.apiKeyId()).map(IamApiKey::apiKeyId))
                    .contains(key.apiKeyId());
        });
    }

    @Test
    void rollsBackKeyMaintenanceAndPermissionsWhenPermissionPersistenceFails() throws Exception {
        var key = createObservationKey("permission rollback");
        var beforeKey = jdbc.queryForMap("select * from sys_api_key where id=?", key.apiKeyId());
        var beforePermissions = jdbc.queryForList(
                "select * from sys_api_key_permission where api_key_id=? order by id", key.apiKeyId());
        assertThat(beforePermissions).isNotEmpty();
        String admin = login("admin");
        jdbc.execute("""
                create function http_api_key_reject_permission_write() returns trigger language plpgsql as $$
                begin
                    raise exception 'synthetic API Key permission insert failure';
                end;
                $$
                """);
        try {
            jdbc.execute("create trigger http_api_key_reject_permission_write before insert on sys_api_key_permission "
                    + "for each row when (new.api_key_id=" + key.apiKeyId()
                    + ") execute function http_api_key_reject_permission_write()");
            var changed = send("PATCH", "/api/v1/security/api-keys/" + key.apiKeyId(), admin,
                    "key-permission-rollback", json.writeValueAsString(Map.of(
                            "keyName", "Must be rolled back", "allowedIpCidrs", List.of("192.0.2.0/24"),
                            "permissionCodes", key.permissionCodes(),
                            "expiresAt", clock.instant().plusSeconds(1200).toString())));
            assertThat(changed.statusCode()).isEqualTo(500);
            assertThat(SQL.get("key-permission-rollback"))
                    .anyMatch(sql -> sql.toLowerCase(java.util.Locale.ROOT).startsWith("insert into sys_api_key_permission"));
            assertThat(jdbc.queryForMap("select * from sys_api_key where id=?", key.apiKeyId()))
                    .as("all credential fields are restored after permission insert failure").isEqualTo(beforeKey);
            assertThat(jdbc.queryForList("select * from sys_api_key_permission where api_key_id=? order by id", key.apiKeyId()))
                    .as("original permission rows and identities are restored").isEqualTo(beforePermissions);
        } finally {
            jdbc.execute("drop trigger if exists http_api_key_reject_permission_write on sys_api_key_permission");
            jdbc.execute("drop function if exists http_api_key_reject_permission_write()");
        }
    }

    @Test
    void recordsObservationsWithoutRestoringSettingsOrRegressingTimestamps() throws Exception {
        IamApiKey original = createObservationKey("observation settings");
        var at = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        apiKeys.save(original.withSettings("Owner changed settings", java.util.Set.of("metadata-release:receiver:read"),
                java.util.Set.of("192.0.2.0/24"), at.plusSeconds(3600), at));
        var permissionIds = jdbc.queryForList("select id from sys_api_key_permission where api_key_id=? order by id",
                Long.class, original.apiKeyId());
        var failed = original.withFailedUse(at, null, "hash mismatch");
        apiKeys.recordFailedUse(failed);
        apiKeys.recordFailedUse(failed);
        var current = apiKeys.findById(1L, 1L, original.apiKeyId()).orElseThrow();
        assertThat(current.failureCount()).isEqualTo(2);
        assertThat(current.keyName()).isEqualTo("Owner changed settings");
        assertThat(current.permissionCodes()).containsExactly("metadata-release:receiver:read");
        assertThat(current.allowedIpCidrs()).containsExactly("192.0.2.0/24");
        assertThat(apiKeys.recordSuccessfulUse(original.withSuccessfulUse(at.plusSeconds(1), "127.0.0.1"))).isTrue();
        apiKeys.recordFailedUse(original.withFailedUse(at.plusSeconds(2), null, "newer failure"));
        assertThat(apiKeys.recordSuccessfulUse(original.withSuccessfulUse(at, "192.0.2.99"))).isTrue();
        current = apiKeys.findById(1L, 1L, original.apiKeyId()).orElseThrow();
        assertThat(current.lastUsedAt()).isEqualTo(at.plusSeconds(1));
        assertThat(current.lastUsedIp()).isEqualTo("127.0.0.1");
        assertThat(current.failureCount()).isZero();
        assertThat(current.riskSummary()).isEqualTo("newer failure");
        assertThat(current.updatedAt()).isEqualTo(at.plusSeconds(2));
        assertThat(current.keyName()).isEqualTo("Owner changed settings");
        assertThat(current.permissionCodes()).containsExactly("metadata-release:receiver:read");
        assertThat(current.allowedIpCidrs()).containsExactly("192.0.2.0/24");
        assertThat(current.expiresAt()).isEqualTo(at.plusSeconds(3600));
        assertThat(jdbc.queryForList("select id from sys_api_key_permission where api_key_id=? order by id",
                Long.class, original.apiKeyId())).isEqualTo(permissionIds);
    }

    private IamApiKey createObservationKey(String name) throws Exception {
        var created = send("POST", "/api/v1/security/api-keys", login("admin"), null, json.writeValueAsString(Map.of(
                "keyName", name, "keyType", "SHORT_TERM", "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(created.statusCode()).isEqualTo(200);
        long id = Long.parseLong(json.readTree(created.body()).path("data").path("apiKey").path("apiKeyId").asText());
        return apiKeys.findById(1L, 1L, id).orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({"disable,false", "disable,true", "revoke,false", "revoke,true",
            "reset,false", "reset,true", "extend,false", "extend,true"})
    void preservesConcurrentKeyMaintenanceWhileRecordingAuthentication(String action, boolean wrongSecret) throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/security/api-keys", admin, null, json.writeValueAsString(Map.of(
                "keyName", "Concurrent " + action + wrongSecret, "keyType", "SHORT_TERM",
                "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(created.statusCode()).isEqualTo(200);
        var data = json.readTree(created.body()).path("data");
        long id = Long.parseLong(data.path("apiKey").path("apiKeyId").asText());
        String raw = data.path("rawApiKey").asText();
        String hashBefore = jdbc.queryForObject("select key_hash from sys_api_key where id=?", String.class, id);
        if (action.equals("extend")) {
            jdbc.update("update sys_api_key set expires_at=now()-interval '1 second' where id=?", id);
        }
        String attempted = wrongSecret
                ? raw.substring(0, raw.length() - 1) + (raw.endsWith("Z") ? "Y" : "Z") : raw;
        var maintenance = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/security/api-keys/" + id + (action.equals("extend") ? "" : "/" + action)))
                .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + admin)
                .header("Content-Type", "application/json")
                .method(action.equals("reset") ? "POST" : "PATCH", HttpRequest.BodyPublishers.ofString(
                        action.equals("extend") ? json.writeValueAsString(Map.of(
                                "expiresAt", clock.instant().plusSeconds(1200).toString())) : "{}"))
                .build();
        var authentication = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/metadata-releases/receiver/identity"))
                .timeout(Duration.ofSeconds(30)).header("X-Api-Key", attempted).GET().build();
        try (Connection guard = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            guard.setAutoCommit(false);
            try (var lock = guard.prepareStatement("select id from sys_api_key where id=? for update")) {
                lock.setLong(1, id);
                lock.executeQuery().close();
            }
            var changing = http.sendAsync(maintenance, HttpResponse.BodyHandlers.ofString());
            awaitKeyUpdateWaiters(1);
            var using = http.sendAsync(authentication, HttpResponse.BodyHandlers.ofString());
            awaitKeyUpdateWaiters(2);
            guard.commit();
            var changed = changing.get(15, java.util.concurrent.TimeUnit.SECONDS);
            var used = using.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(changed.statusCode()).isEqualTo(200);
            assertThat(used.statusCode()).as(action + " cannot be overwritten by authentication").isEqualTo(401);
            assertThat(jdbc.queryForObject("select status from sys_api_key where id=?", String.class, id))
                    .isEqualTo(action.equals("disable") ? "DISABLED" : action.equals("revoke") ? "REVOKED" : "ACTIVE");
            if (action.equals("reset")) {
                assertThat(jdbc.queryForObject("select key_hash from sys_api_key where id=?", String.class, id))
                        .isNotEqualTo(hashBefore);
                String reset = json.readTree(changed.body()).path("data").path("rawApiKey").asText();
                assertThat(http.send(HttpRequest.newBuilder(authentication.uri()).header("X-Api-Key", reset)
                        .GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            }
            assertThat(http.send(HttpRequest.newBuilder(authentication.uri()).header("X-Api-Key", raw)
                    .GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(action.equals("extend") ? 200 : 401);
        }
    }

    @ParameterizedTest
    @CsvSource({"disable,false", "disable,true", "revoke,false", "revoke,true",
            "reset,false", "reset,true", "extend,false", "extend,true"})
    void preservesAuthenticationObservationsWhenKeyMaintenanceWaitsBehindAuthentication(
            String action, boolean wrongSecret) throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/security/api-keys", admin, null, json.writeValueAsString(Map.of(
                "keyName", "Authentication first " + action + wrongSecret, "keyType", "SHORT_TERM",
                "permissionCodes", List.of("metadata-release:receiver:receive"),
                "expiresAt", clock.instant().plusSeconds(600).toString())));
        assertThat(created.statusCode()).isEqualTo(200);
        var data = json.readTree(created.body()).path("data");
        long id = Long.parseLong(data.path("apiKey").path("apiKeyId").asText());
        String raw = data.path("rawApiKey").asText();
        String invalid = raw.substring(0, raw.length() - 1) + (raw.endsWith("Z") ? "Y" : "Z");
        assertThat(apiKeyIdentity(raw).statusCode()).isEqualTo(200);
        assertThat(apiKeyIdentity(invalid).statusCode()).isEqualTo(401);
        var before = apiKeys.findById(1L, 1L, id).orElseThrow();
        assertThat(before.lastUsedAt()).isNotNull();
        assertThat(before.lastFailedAt()).isNotNull();
        assertThat(before.failureCount()).isEqualTo(1);
        var extendedTo = clock.instant().plusSeconds(1200).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var maintenance = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/security/api-keys/" + id + (action.equals("extend") ? "" : "/" + action)))
                .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + admin)
                .header("Content-Type", "application/json")
                .method(action.equals("reset") ? "POST" : "PATCH", HttpRequest.BodyPublishers.ofString(
                        action.equals("extend") ? json.writeValueAsString(Map.of("expiresAt", extendedTo.toString())) : "{}"))
                .build();
        var authentication = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                        + "/api/v1/metadata-releases/receiver/identity"))
                .timeout(Duration.ofSeconds(30)).header("X-Api-Key", wrongSecret ? invalid : raw).GET().build();
        try (Connection guard = java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            guard.setAutoCommit(false);
            try (var lock = guard.prepareStatement("select id from sys_api_key where id=? for update")) {
                lock.setLong(1, id);
                lock.executeQuery().close();
            }
            var using = http.sendAsync(authentication, HttpResponse.BodyHandlers.ofString());
            awaitKeyUpdateWaiters(1);
            var changing = http.sendAsync(maintenance, HttpResponse.BodyHandlers.ofString());
            awaitKeyUpdateWaiters(2);
            guard.commit();
            var used = using.get(15, java.util.concurrent.TimeUnit.SECONDS);
            var changed = changing.get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(used.statusCode()).as("authentication completes before " + action)
                    .isEqualTo(wrongSecret ? 401 : 200);
            assertThat(changed.statusCode()).isEqualTo(200);
            var current = apiKeys.findById(1L, 1L, id).orElseThrow();
            assertThat(current.status()).isEqualTo(action.equals("disable") ? IamApiKeyStatus.DISABLED
                    : action.equals("revoke") ? IamApiKeyStatus.REVOKED : IamApiKeyStatus.ACTIVE);
            if (action.equals("extend")) {
                assertThat(current.expiresAt()).isEqualTo(extendedTo);
            }
            SoftAssertions.assertSoftly(softly -> {
                if (wrongSecret) {
                    softly.assertThat(current.lastUsedAt()).as("previous successful use remains").isEqualTo(before.lastUsedAt());
                    softly.assertThat(current.lastFailedAt()).as("latest failed use survives maintenance").isAfter(before.lastFailedAt());
                } else {
                    softly.assertThat(current.lastUsedAt()).as("latest successful use survives maintenance").isAfter(before.lastUsedAt());
                    softly.assertThat(current.lastFailedAt()).as("previous failed use remains").isEqualTo(before.lastFailedAt());
                }
                softly.assertThat(current.lastUsedIp()).as("successful source IP remains").isEqualTo(before.lastUsedIp());
                if (action.equals("reset")) {
                    softly.assertThat(current.failureCount()).as("reset clears failure count").isZero();
                    softly.assertThat(current.lastRiskAt()).as("reset clears risk time").isNull();
                    softly.assertThat(current.riskLevel()).as("reset clears risk level").isNull();
                    softly.assertThat(current.riskSummary()).as("reset clears risk summary").isNull();
                    softly.assertThat(current.resetCount()).isEqualTo(before.resetCount() + 1);
                    softly.assertThat(current.lastResetAt()).isNotNull();
                    softly.assertThat(current.keyHash().equals(before.keyHash())).as("reset replaces secret").isFalse();
                } else {
                    softly.assertThat(current.failureCount()).as("latest authentication failure count survives maintenance")
                            .isEqualTo(wrongSecret ? 2 : 0);
                    softly.assertThat(current.lastRiskAt()).as("latest risk time survives maintenance")
                            .isEqualTo(wrongSecret ? current.lastFailedAt() : before.lastRiskAt());
                    softly.assertThat(current.riskLevel()).isEqualTo(before.riskLevel());
                    softly.assertThat(current.riskSummary()).isEqualTo(before.riskSummary());
                }
            });
            if (action.equals("reset")) {
                String reset = json.readTree(changed.body()).path("data").path("rawApiKey").asText();
                assertThat(apiKeyIdentity(reset).statusCode()).isEqualTo(200);
            }
            assertThat(apiKeyIdentity(raw).statusCode()).isEqualTo(action.equals("extend") ? 200 : 401);
        }
    }

    private void awaitKeyUpdateWaiters(int expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        do {
            Integer count = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity where datname=current_database()
                    and wait_event_type='Lock' and (
                        lower(query) ~ 'update[[:space:]]+sys_api_key[[:space:]]'
                        or lower(query) ~ 'select.*from[[:space:]]+sys_api_key[[:space:]].*for[[:space:]]+update'
                    )
                    """, Integer.class);
            if (count != null && count >= expected) { return; }
            Thread.sleep(20);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Concurrent Key update did not reach the controlled row lock");
    }

    @Test
    void rebuildsExternalSessionFromOneCurrentUserReadAndStillRejectsIdentityRevocation() throws Exception {
        String admin = login("admin");
        var created = send("POST", "/api/v1/iam/users", admin, null, json.writeValueAsString(Map.of(
                "userType", "INTERNAL", "username", "sql-external-reader", "password", PASSWORD,
                "displayName", "SQL external reader")));
        assertThat(created.statusCode()).isEqualTo(200);
        long userId = Long.parseLong(json.readTree(created.body()).path("data").path("userId").asText());
        var actor = io.saasforge.metadata.installation.MetadataMaintenanceActor.system("test:http-external-authority");
        var observed = io.saasforge.iam.core.directory.IamExternalIdentity.observed(750001L, 1L, EXTERNAL_SOURCE,
                new io.saasforge.iam.core.directory.DirectoryUserSnapshot("-750001", "sql-ding-id", null,
                        "SQL employee", null, null, null, false), null, null, actor, clock.instant());
        externalIdentities.insert(observed);
        var identity = observed.bind(userId, actor, clock.instant());
        assertThat(externalIdentities.update(identity, observed.versionNo())).isTrue();
        var app = new io.saasforge.security.AppContext(1L, "platform", "Platform Console", 0L);
        var origin = io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity(
                EXTERNAL_SOURCE.sourceCode(), identity.identityId(), identity.authenticationVersion());
        var issued = issuer.complete(userId, new io.saasforge.app.auth.client.AppClientContext(app,
                "platform-admin-web", io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB),
                origin, clock.instant().plusSeconds(600));
        String token = issued.authToken().accessToken();
        resultsFile = "target/http-auth-external-sql-results.json";
        probe("external-no-role-me", "GET", "/api/v1/auth/me", token, 200);
        var statements = List.copyOf(SQL.get("external-no-role-me"));
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values(750010,1,'SQL_EXTERNAL_READER','SQL external reader','INTERNAL','ACTIVE',now(),now())");
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(750011,1,?,750010,now())", userId);
        jdbc.update("insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at) select 750012,1,750010,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code='iam:role:read'");
        jdbc.update("insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at) values(750013,1,'iam:role','ALL',now(),now()) on conflict do nothing");
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) select 750014,1,750010,id,now() from sys_data_scope where tenant_id=1 and resource_code='iam:role' and scope_type='ALL'");
        probe("external-role-me", "GET", "/api/v1/auth/me", token, 200);
        assertThat(statements.stream().filter(sql -> sql.toLowerCase(java.util.Locale.ROOT).contains(" from sys_user ")).count()).isEqualTo(1);
        assertThat(SQL.get("external-role-me").stream().filter(sql -> sql.toLowerCase(java.util.Locale.ROOT).contains(" from sys_user ")).count()).isEqualTo(1);
        assertThat(statements).hasSize(7);
        assertThat(SQL.get("external-role-me")).hasSize(7);
        try {
            jdbc.update("update sys_user set status='DISABLED',version_no=version_no+1,updated_at=now(),updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:http-external-authority' where id=?", userId);
            assertThat(send("GET", "/api/v1/auth/me", token, null, null).statusCode()).isEqualTo(403);
        } finally {
            jdbc.update("update sys_user set status='ACTIVE',version_no=version_no+1,updated_at=now(),updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:http-external-authority' where id=?", userId);
        }
        try {
            jdbc.update("update sys_app_client set status='DISABLED' where client_code='platform-admin-web'");
            assertThat(send("GET", "/api/v1/auth/me", token, null, null).statusCode()).isEqualTo(401);
        } finally {
            jdbc.update("update sys_app_client set status='ACTIVE' where client_code='platform-admin-web'");
        }
        var unbound = identity.unbind(userId, actor, clock.instant());
        assertThat(externalIdentities.update(unbound, identity.versionNo())).isTrue();
        assertThat(send("GET", "/api/v1/auth/me", token, null, null).statusCode()).isEqualTo(401);
        assertThat(send("POST", "/api/v1/auth/refresh", null, null, json.writeValueAsString(Map.of(
                "clientCode", "platform-admin-web", "refreshToken", issued.refreshSession().refreshToken()))).statusCode()).isEqualTo(401);
    }

    @Test
    void authenticatesOpaqueAndCompactShapedGrantsOnceAndRechecksRevocationAndExpiry() throws Exception {
        resultsFile = "target/http-auth-grant-sql-results.json";
        long issuer = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        long id = 730001;
        for (String code : List.of("opaque-sql-probe-grant", "eyJ0eXAiOiJKV1QifQ.e30.c2lnbg",
                "eyJhbGciOiJIUzI1NiJ9.e30.c2lnbg")) {
            long grantId = id++;
            verificationRepository.saveGrant(io.saasforge.verification.domain.VerificationGrant.direct(
                    grantId, 1L, 1L, io.saasforge.verification.domain.VerificationPurpose.of("HTTP_SQL_PROBE"),
                    verificationProperties.hashGrantCode(code), java.util.Set.of("verification:probe:read"),
                    clock.instant().plusSeconds(600), "SYS_USER", Long.toString(issuer), clock.instant()));
            probe("grant-active-" + grantId, "GET", "/api/v1/test/http-auth/grant", code, 200);
            assertThat(results.getLast().get("count")).isEqualTo(2);
            assertThat(results.getLast().get("sql").toString()).contains("verification_grant", "sys_app");
            var response = send("GET", "/api/v1/test/http-auth/grant", code, null, null);
            assertThat(json.readTree(response.body()).path("appId").asText()).isEqualTo("1");
            jdbc.update("update verification_grant set status='REVOKED',revoked_at=now(),updated_at=now(),version_no=version_no+1 where id=?", grantId);
            probe("grant-revoked-" + grantId, "GET", "/api/v1/test/http-auth/grant", code, 401);
            assertThat(results.getLast().get("count")).isEqualTo(1);
        }
        String expired = "expired-sql-probe-grant";
        verificationRepository.saveGrant(io.saasforge.verification.domain.VerificationGrant.direct(
                id, 1L, 1L, io.saasforge.verification.domain.VerificationPurpose.of("HTTP_SQL_PROBE"),
                verificationProperties.hashGrantCode(expired), java.util.Set.of(),
                clock.instant().minusSeconds(1), "SYS_USER", Long.toString(issuer), clock.instant().minusSeconds(600)));
        probe("grant-expired", "GET", "/api/v1/test/http-auth/grant", expired, 401);
        assertThat(results.getLast().get("count")).isEqualTo(1);
    }

    private tools.jackson.databind.JsonNode loginData(String account, String clientCode) throws Exception {
        var response = send("POST", "/api/v1/auth/login", null, null, json.writeValueAsString(Map.of(
                "clientCode", clientCode, "account", account, "password", PASSWORD)));
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private void check(List<Map<String, Object>> checks, String label, String token, int expected) throws Exception {
        var response = send("GET", "/api/v1/iam/roles", token, null, null);
        assertThat(response.statusCode()).as(label).isEqualTo(expected);
        checks.add(Map.of("scenario", label, "status", response.statusCode()));
    }

    private void insertPermission(long id, long appId) {
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,
                    permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                select ?,null,?,'APP',permission_code,permission_name,permission_type,resource_code,action_code,'ACTIVE',
                    api_key_enabled,api_key_risk_level,now(),now(),'SYSTEM','test:http-auth-sql','SYSTEM','test:http-auth-sql',0
                from sys_permission where metadata_scope='GLOBAL' and permission_code='iam:role:read'
                """, id, appId);
    }

    private void permissionStatus(long id, String status) {
        jdbc.update("""
                update sys_permission set status=?,version_no=version_no+1,updated_at=now(),
                    updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:http-auth-sql' where id=?
                """, status, id);
    }

    private String login(String account) throws Exception {
        var response = send("POST", "/api/v1/auth/login", null, null, json.writeValueAsString(Map.of(
                "clientCode", "platform-admin-web", "account", account, "password", PASSWORD)));
        assertThat(response.statusCode()).isEqualTo(200);
        String token = json.readTree(response.body()).path("data").path("accessToken").asText();
        assertThat(token).isNotBlank();
        return token;
    }

    private void probe(String label, String method, String path, String token, int expectedStatus) throws Exception {
        var response = send(method, path, token, label, null);
        var statements = List.copyOf(SQL.getOrDefault(label, List.of()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("label", label); result.put("method", method); result.put("path", path);
        result.put("status", response.statusCode()); result.put("count", statements.size()); result.put("sql", statements);
        results.add(result);
        Files.writeString(Path.of(resultsFile), json.writerWithDefaultPrettyPrinter().writeValueAsString(results));
        assertThat(response.statusCode()).as(label).isEqualTo(expectedStatus);
    }

    private HttpResponse<String> send(String method, String path, String token, String label, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(30));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (label != null) request.header("X-Sql-Probe", label);
        if (body != null) request.header("Content-Type", "application/json");
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean io.saasforge.iam.port.directory.DirectorySourceRegistry probeDirectorySources() {
            return new io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry(
                    List.of(new io.saasforge.iam.core.directory.DirectorySourceDefinition(EXTERNAL_SOURCE,
                            "SQL employees", java.util.Set.of("platform"), 100)), Map.of(EXTERNAL_SOURCE,
                    (source, page, size) -> { throw new IllegalStateException("HTTP authentication must not call a directory gateway"); }));
        }
        @Bean io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry probeSsoPolicies() {
            return new io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry(List.of(
                    new io.saasforge.app.auth.dingtalk.DingtalkSsoPolicy(1L, 1L, "admin", "admin-dingtalk", "platform-admin-web", EXTERNAL_SOURCE,
                            URI.create("https://sso.example.test/login-ding.html#/login"), URI.create("https://api.example.test/"),
                            URI.create("https://web.example.test/login/external/dingtalk/callback"), "sql-probe", "synthetic-app")));
        }
        @Bean SqlProbe sqlProbe() { return new SqlProbe(); }
        @Bean GrantProbeController grantProbeController() { return new GrantProbeController(); }
        @Bean OncePerRequestFilter probeFilter() {
            return new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                        FilterChain chain) throws ServletException, IOException {
                    String label = request.getHeader("X-Sql-Probe");
                    if (label != null) { SQL.put(label, new CopyOnWriteArrayList<>()); LABEL.set(label); }
                    try { chain.doFilter(request, response); } finally { LABEL.remove(); }
                }
            };
        }
    }

    @org.springframework.boot.test.context.TestComponent
    @org.springframework.web.bind.annotation.RestController
    static class GrantProbeController {
        @org.springframework.web.bind.annotation.GetMapping("/api/v1/test/http-auth/grant")
        @io.saasforge.app.web.security.RequirePrincipal(io.saasforge.security.PrincipalType.GRANT)
        Map<String, String> currentGrant() {
            var context = io.saasforge.security.SecurityContextHolder.requireContext();
            return Map.of("appId", context.appId().toString(), "tenantId", context.tenantId().toString());
        }
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SqlProbe implements Interceptor {
        @Override public Object intercept(Invocation invocation) throws Throwable {
            String label = LABEL.get();
            if (label != null) SQL.get(label).add(((StatementHandler) invocation.getTarget()).getBoundSql().getSql().replaceAll("\\s+", " ").trim());
            return invocation.proceed();
        }
    }
}
