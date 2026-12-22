package io.saasforge.app.auth.dingtalk;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Cipher;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Controlled company HTTP endpoints, real application security/worker, and a fresh PostgreSQL schema. */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DingtalkSimpleConfigurationFlowPostgresTest {
    private static final JsonMapper JSON = JsonContractSupport.strictMapper();
    private static final String CLIENT = "platform-admin-web";
    private static final String NAMESPACE = "dingtalk-directory";
    private static final String VERIFIER = "v".repeat(43);
    private static final String PASSWORD = "Test-only-" + UUID.randomUUID();
    private static final KeyPair RSA = rsaKeyPair();
    private static final AtomicReference<MockMvc> API = new AtomicReference<>();
    private static final AtomicReference<Throwable> HTTP_FAILURE = new AtomicReference<>();
    private static final AtomicBoolean DEPARTED = new AtomicBoolean();
    private static final List<Integer> DIRECTORY_PAGES = new CopyOnWriteArrayList<>();
    private static final List<String> COMPANY_TOKENS = new CopyOnWriteArrayList<>();
    private static final ExecutorService HTTP_THREADS = Executors.newCachedThreadPool();
    private static final HttpServer COMPANY = companyServer();
    private static final String ORIGIN = "http://127.0.0.1:" + COMPANY.getAddress().getPort();
    private static final URI BASE = URI.create(ORIGIN + "/");
    private static final HttpClient BROWSER = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AsyncJobWorker worker;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.enabled", () -> true);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "dingtalk-simple-flow-test");
        // These are the only DingTalk properties; source/client/page size are application registration.
        registry.add("saasforge.dingtalk.sync.url", () -> ORIGIN + "/dingTalk/api/v1/open/getDingUser?companyObject=controlled-company");
        registry.add("saasforge.dingtalk.sync.key", () -> Base64.getEncoder().encodeToString(RSA.getPrivate().getEncoded()));
        registry.add("saasforge.dingtalk.login.tenants[0].tenant-id", () -> "1");
        registry.add("saasforge.dingtalk.login.tenants[0].tenant-code", () -> "admin");
        registry.add("saasforge.dingtalk.login.tenants[0].login-entry-code", () -> "admin-dingtalk");
        registry.add("saasforge.dingtalk.login.tenants[0].url", () -> ORIGIN + "/login-ding.html?url="
                + encode(BASE.toString()) + "&channel=controlled&appid=controlled-external-app#/login");
        registry.add("saasforge.dingtalk.login.tenants[0].source-code", () -> "employees");
        registry.add("saasforge.dingtalk.login.tenants[0].enterprise-namespace", () -> NAMESPACE);
    }

    @AfterAll
    static void closeCompanyServer() {
        COMPANY.stop(0);
        HTTP_THREADS.shutdownNow();
        BROWSER.close();
    }

    @Test
    void threePropertiesSupportSyncExplicitTenantGrantQrLoginRefreshAndDepartureRevocation() throws Exception {
        API.set(mvc);
        assertThat(jdbc.queryForObject("SHOW server_version", String.class)).startsWith("18");
        // Explicit registration for this controlled browser; the real origin validator remains enabled.
        assertThat(jdbc.update("UPDATE sys_app_client SET allowed_origins=CAST(? AS jsonb) WHERE client_code=?",
                JSON.writeValueAsString(List.of(ORIGIN)), CLIENT)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action='iam.admin.initialize' "
                + "AND actor_type='SYSTEM' AND actor_id IS NULL AND execution_reference='bootstrap:dingtalk-simple-flow-test'", Long.class))
                .isZero();
        var bootstrapActor = jdbc.queryForMap("SELECT created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference FROM sys_user WHERE username='admin' AND user_type='INTERNAL'");
        assertThat(bootstrapActor).containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("created_execution_reference", "migration:V20261117102501")
                .containsEntry("updated_by_type", "SYSTEM").containsEntry("updated_by_id", null)
                .containsEntry("updated_execution_reference", "bootstrap:dingtalk-simple-flow-test");

        var bootstrap = request("GET", "/api/v1/auth/bootstrap?clientCode=" + CLIENT, null, null, ORIGIN);
        assertThat(bootstrap.statusCode()).isEqualTo(200);
        assertThat(data(bootstrap).path("externalLoginProviders").get(0).path("code").asText()).isEqualTo("dingtalk");
        var nativeLogin = request("POST", "/api/v1/auth/login", null,
                Map.of("clientCode", CLIENT, "account", "admin", "password", PASSWORD), ORIGIN);
        assertThat(nativeLogin.statusCode()).isEqualTo(200);
        var administrator = data(nativeLogin);
        assertThat(administrator.path("status").asText()).isEqualTo("AUTHENTICATED");
        String adminToken = administrator.path("accessToken").asText();
        assertThat(adminToken).isNotBlank();
        long membershipCount = count("sys_user_tenant");
        long roleCount = count("sys_user_role");
        long organizationCount = count("sys_org_member");

        assertThat(request("GET", "/api/v1/iam/identity-sync/sources", null, null, ORIGIN).statusCode()).isEqualTo(401);
        var sources = request("GET", "/api/v1/iam/identity-sync/sources", adminToken, null, ORIGIN);
        assertThat(sources.statusCode()).isEqualTo(200);
        assertThat(data(sources).size()).isEqualTo(1);
        assertThat(data(sources).get(0).path("sourceCode").asText()).isEqualTo("employees");

        var imported = synchronize(adminToken, "initial-import");
        assertThat(imported.path("createdCount").asLong()).isEqualTo(101);
        assertThat(imported.path("processedCount").asLong()).isEqualTo(101);
        assertThat(DIRECTORY_PAGES).containsExactly(1, 2);
        assertThat(count("sys_user_external_identity")).isEqualTo(101);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sys_user WHERE password_hash IS NULL AND user_type='INTERNAL'", Long.class))
                .isEqualTo(101);
        assertThat(count("sys_user_tenant")).isEqualTo(membershipCount);
        assertThat(count("sys_user_role")).isEqualTo(roleCount);
        assertThat(count("sys_org_member")).isEqualTo(organizationCount);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM iam_user_directory_sync_item WHERE actor_type='SYSTEM' "
                + "AND actor_id IS NULL AND execution_reference LIKE 'async-job:%'", Long.class)).isEqualTo(101);

        Long employee = jdbc.queryForObject("SELECT user_id FROM sys_user_external_identity WHERE source_code='employees' "
                + "AND enterprise_namespace=? AND external_user_uuid='-101'", Long.class, NAMESPACE);
        assertThat(employee).isPositive();
        var startBody = Map.of("clientCode", CLIENT, "challengeDigest", challenge());
        assertThat(request("POST", "/api/v1/auth/external/dingtalk/start", null, startBody, null).statusCode()).isEqualTo(401);
        assertThat(request("POST", "/api/v1/auth/external/dingtalk/start", null, startBody, "https://unregistered.example.test").statusCode())
                .isEqualTo(401);
        var forged = Map.of("clientCode", CLIENT, "challengeDigest", challenge(), "tenantId", "1");
        assertThat(request("POST", "/api/v1/auth/external/dingtalk/start", null, forged, ORIGIN).statusCode()).isEqualTo(400);
        String ungrantedCode = scanAndCallback();
        var denied = exchange(ungrantedCode);
        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(denied.body()).path("code").asText()).isEqualTo("AUTH_TENANT_DENIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_external_login_attempt WHERE status='CONSUMED'", Long.class))
                .isEqualTo(1);
        assertThat(exchange(ungrantedCode).statusCode()).isEqualTo(401);
        assertThat(count("auth_refresh_session")).isEqualTo(1);

        var granted = request("POST", "/api/v1/iam/tenants/1/users", adminToken,
                Map.of("userIds", List.of(employee.toString()), "grantSuperAdmin", false), ORIGIN);
        assertThat(granted.statusCode()).isEqualTo(200);
        assertThat(count("sys_user_tenant")).isEqualTo(membershipCount + 1);
        assertThat(count("sys_user_role")).isEqualTo(roleCount);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sys_user_role WHERE user_id=?", Long.class, employee)).isZero();

        var externalLogin = exchange(scanAndCallback());
        assertThat(externalLogin.statusCode()).isEqualTo(200);
        var employeeLogin = data(externalLogin);
        assertThat(employeeLogin.path("status").asText()).isEqualTo("AUTHENTICATED");
        String employeeToken = employeeLogin.path("accessToken").asText();
        assertMe(employeeToken, employee);
        assertThat(request("POST", "/api/v1/iam/identity-sync/runs", employeeToken,
                Map.of("sourceCode", "employees", "requestId", "ordinary-user-denied"), ORIGIN).statusCode()).isEqualTo(403);
        assertThat(count("iam_user_directory_sync_run")).isEqualTo(1);
        assertThat(DIRECTORY_PAGES).containsExactly(1, 2);
        var refreshed = refresh(employeeLogin.path("refreshToken").asText());
        assertThat(refreshed.statusCode()).isEqualTo(200);
        var employeeRefresh = data(refreshed);
        assertMe(employeeRefresh.path("accessToken").asText(), employee);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_refresh_session WHERE principal_id=? "
                + "AND authentication_origin='EXTERNAL_IDENTITY' AND external_identity_id IS NOT NULL "
                + "AND authentication_version IS NOT NULL", Long.class, employee)).isEqualTo(1);

        DEPARTED.set(true);
        var departed = synchronize(adminToken, "explicit-departure");
        assertThat(departed.path("departedCount").asLong()).isEqualTo(1);
        // A new run advances each identity's lastSyncRunId even when the profile is unchanged.
        assertThat(departed.path("updatedCount").asLong()).isEqualTo(100);
        assertThat(departed.path("unchangedCount").asLong()).isZero();
        assertThat(DIRECTORY_PAGES).containsExactly(1, 2, 1, 2);
        assertThat(jdbc.queryForObject("SELECT status FROM sys_user_external_identity WHERE user_id=?", String.class, employee))
                .isEqualTo("INACTIVE");
        assertThat(jdbc.queryForObject("SELECT status FROM auth_refresh_session WHERE id=?", String.class,
                Long.parseLong(employeeRefresh.path("sessionId").asText()))).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT status FROM auth_refresh_session WHERE id=?", String.class,
                Long.parseLong(administrator.path("sessionId").asText()))).isEqualTo("ACTIVE");
        assertThat(request("GET", "/api/v1/auth/me", employeeRefresh.path("accessToken").asText(), null, ORIGIN).statusCode())
                .isEqualTo(401);
        assertThat(refresh(employeeRefresh.path("refreshToken").asText()).statusCode()).isEqualTo(401);
        assertMe(adminToken, 1L);
        assertThat(refresh(administrator.path("refreshToken").asText()).statusCode()).isEqualTo(200);
        assertThat(count("sys_user_tenant")).isEqualTo(membershipCount + 1);
        assertThat(count("sys_user_role")).isEqualTo(roleCount);
        assertThat(count("sys_org_member")).isEqualTo(organizationCount);
        assertNoCompanyCredentialsPersisted();
        assertThat(HTTP_FAILURE.get()).isNull();
    }

    private JsonNode synchronize(String adminToken, String requestId) throws Exception {
        var started = request("POST", "/api/v1/iam/identity-sync/runs", adminToken,
                Map.of("sourceCode", "employees", "requestId", requestId), ORIGIN);
        assertThat(started.statusCode()).isEqualTo(200);
        var run = data(started);
        assertThat(run.path("status").asText()).isEqualTo("QUEUED");
        long jobId = Long.parseLong(run.path("jobId").asText());
        assertThat(jdbc.queryForObject("SELECT requested_by_id FROM iam_user_directory_sync_run WHERE id=?", Long.class,
                Long.parseLong(run.path("runId").asText()))).isEqualTo(1L);
        assertThat(worker.runById(jobId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM async_job WHERE job_id=?", String.class, jobId)).isEqualTo("SUCCEEDED");
        var result = request("GET", "/api/v1/iam/identity-sync/runs/" + run.path("runId").asText(), adminToken, null, ORIGIN);
        assertThat(result.statusCode()).isEqualTo(200);
        var completed = data(result);
        assertThat(completed.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("scanComplete").asBoolean()).isTrue();
        assertThat(completed.path("sourceTotal").asLong()).isEqualTo(101);
        assertThat(completed.path("failedCount").asLong()).isZero();
        var items = request("GET", "/api/v1/iam/identity-sync/runs/" + run.path("runId").asText()
                + "/items?pageNo=2&pageSize=100", adminToken, null, ORIGIN);
        assertThat(items.statusCode()).isEqualTo(200);
        assertThat(data(items).path("total").asLong()).isEqualTo(101);
        assertThat(data(items).path("items").size()).isEqualTo(1);
        return completed;
    }

    private String scanAndCallback() throws Exception {
        var started = request("POST", "/api/v1/auth/external/dingtalk/start", null,
                Map.of("clientCode", CLIENT, "challengeDigest", challenge()), ORIGIN);
        assertThat(started.statusCode()).isEqualTo(200);
        assertThat(started.headers().firstValue("Cache-Control")).contains("no-store");
        URI scan = URI.create(data(started).path("authorizationUri").asText());
        assertThat(scan.getFragment()).isEqualTo("/login");
        assertThat(scan.getPath()).isEqualTo("/login-ding.html");
        assertThat(query(scan, "channel")).isEqualTo("controlled");
        assertThat(query(scan, "appid")).isEqualTo("controlled-external-app");
        var scanResponse = browserGet(URI.create(scan.toASCIIString().split("#", 2)[0]));
        assertThat(scanResponse.statusCode()).isEqualTo(303);
        URI callback = URI.create(scanResponse.headers().firstValue("Location").orElseThrow());
        assertThat(callback.getPath()).startsWith("/api/v1/auth/external/dingtalk/callback/");
        var verified = browserGet(callback);
        assertThat(verified.statusCode()).isEqualTo(303);
        assertThat(verified.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(verified.headers().firstValue("Referrer-Policy")).contains("no-referrer");
        URI frontend = URI.create(verified.headers().firstValue("Location").orElseThrow());
        assertThat(frontend.getPath()).isEqualTo("/login/external/dingtalk/callback");
        assertThat(frontend.getQuery()).startsWith("code=").doesNotContain("access_token", "refresh_token", "token_prefix");
        assertThat(browserGet(frontend).statusCode()).isEqualTo(200);
        return query(frontend, "code");
    }

    private void assertMe(String token, Long userId) throws Exception {
        var me = request("GET", "/api/v1/auth/me", token, null, ORIGIN);
        assertThat(me.statusCode()).isEqualTo(200);
        var context = data(me);
        assertThat(context.path("app").path("appId").asText()).isEqualTo("1");
        assertThat(context.path("tenant").path("tenantId").asText()).isEqualTo("1");
        assertThat(context.path("principal").path("principalId").asText()).isEqualTo(userId.toString());
        if (!userId.equals(1L)) {
            assertThat(context.path("roleCodes").toString()).doesNotContain("SUPER_ADMIN");
        }
    }

    private void assertNoCompanyCredentialsPersisted() {
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name='auth_external_login_attempt'", String.class))
                .doesNotContain("access_token", "exchange_code", "verifier");
        for (String table : List.of("auth_external_login_attempt", "auth_refresh_session", "sys_user_external_identity",
                "iam_user_directory_sync_run", "iam_user_directory_sync_item", "async_job", "audit_log")) {
            for (String token : COMPANY_TOKENS) {
                assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " t WHERE position(? IN row_to_json(t)::text)>0",
                        Long.class, token)).as("company token persisted in %s", table).isZero();
            }
        }
    }

    private HttpResponse<String> exchange(String code) throws Exception {
        return request("POST", "/api/v1/auth/external/dingtalk/exchange", null,
                Map.of("clientCode", CLIENT, "code", code, "verifier", VERIFIER), ORIGIN);
    }

    private HttpResponse<String> refresh(String token) throws Exception {
        return request("POST", "/api/v1/auth/refresh", null, Map.of("clientCode", CLIENT, "refreshToken", token), ORIGIN);
    }

    private static HttpResponse<String> request(String method, String path, String token, Object body, String origin) throws Exception {
        var request = HttpRequest.newBuilder(BASE.resolve(path)).timeout(Duration.ofSeconds(30));
        if (origin != null) { request.header("Origin", origin); }
        if (token != null) { request.header("Authorization", "Bearer " + token); }
        if (body != null) { request.header("Content-Type", "application/json"); }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return BROWSER.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> browserGet(URI uri) throws Exception {
        return BROWSER.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode data(HttpResponse<String> response) { return JSON.readTree(response.body()).path("data"); }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private static String challenge() { return Sha256Digests.bytes(VERIFIER.getBytes(StandardCharsets.UTF_8)); }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String query(URI uri, String name) {
        return Arrays.stream(uri.getRawQuery().split("&")).map(pair -> pair.split("=", 2)).filter(pair -> pair[0].equals(name))
                .map(pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)).findFirst().orElseThrow();
    }

    private static KeyPair rsaKeyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }

    private static HttpServer companyServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(HTTP_THREADS);
            server.createContext("/dingTalk/api/v1/open/getDingUser", exchange -> guarded(exchange, () -> directory(exchange)));
            server.createContext("/login-ding.html", exchange -> guarded(exchange, () -> companyScan(exchange)));
            server.createContext("/api/v1", exchange -> guarded(exchange, () -> application(exchange)));
            server.createContext("/login/external/dingtalk/callback", exchange -> guarded(exchange,
                    () -> respond(exchange, 200, "Controlled browser callback".getBytes(StandardCharsets.UTF_8))));
            server.start();
            return server;
        } catch (IOException failure) { throw new ExceptionInInitializerError(failure); }
    }

    private static void directory(HttpExchange exchange) throws Exception {
        assertThat(exchange.getRequestMethod()).isEqualTo("POST");
        assertThat(query(exchange.getRequestURI(), "companyObject")).isEqualTo("controlled-company");
        int page = Integer.parseInt(query(exchange.getRequestURI(), "pageNo"));
        assertThat(Integer.parseInt(query(exchange.getRequestURI(), "pageSize"))).isEqualTo(100);
        assertThat(page).isBetween(1, 2);
        String timestamp = exchange.getRequestHeaders().getFirst("timestamp");
        assertThat(Math.abs(Instant.now().toEpochMilli() - Long.parseLong(timestamp))).isLessThan(30_000);
        var cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.DECRYPT_MODE, RSA.getPublic());
        assertThat(new String(cipher.doFinal(Base64.getDecoder().decode(exchange.getRequestHeaders().getFirst("sign"))), StandardCharsets.UTF_8))
                .isEqualTo(timestamp);
        DIRECTORY_PAGES.add(page);
        var entries = new ArrayList<Map<String, Object>>();
        for (int index = (page - 1) * 100; index < Math.min(page * 100, 101); index++) {
            entries.add(Map.of("uuid", -101L - index, "userId", "controlled-ding-" + index,
                    "unionId", "controlled-union-" + index, "name", "Controlled employee " + index,
                    "isFired", index == 0 && DEPARTED.get() ? 1 : 0));
        }
        var body = Map.of("code", 100, "data", Map.of("pageNum", page, "pageSize", 100, "total", 101, "list", entries));
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        respond(exchange, 200, JSON.writeValueAsBytes(body));
    }

    private static void companyScan(HttpExchange exchange) throws Exception {
        assertThat(exchange.getRequestMethod()).isEqualTo("GET");
        assertThat(query(exchange.getRequestURI(), "channel")).isEqualTo("controlled");
        assertThat(query(exchange.getRequestURI(), "appid")).isEqualTo("controlled-external-app");
        URI callback = URI.create(query(exchange.getRequestURI(), "url"));
        assertThat(callback.getHost()).isEqualTo("127.0.0.1");
        assertThat(callback.getPort()).isEqualTo(COMPANY.getAddress().getPort());
        assertThat(callback.getPath()).startsWith("/api/v1/auth/external/dingtalk/callback/");
        String token = DingtalkSsoTokenDecoderTest.token("HS256",
                Map.of("userId", "-101", "exp", Instant.now().plusSeconds(300).getEpochSecond(),
                        "tenantId", "999", "appId", "999", "sourceCode", "other", "roles", List.of("SUPER_ADMIN")));
        COMPANY_TOKENS.add(token);
        String refreshToken = "controlled-company-refresh-" + UUID.randomUUID();
        COMPANY_TOKENS.add(refreshToken);
        exchange.getResponseHeaders().set("Location", callback + "?access_token=" + encode(token)
                + "&refresh_token=" + encode(refreshToken) + "&token_prefix=dd");
        respond(exchange, 303, new byte[0]);
    }

    private static void application(HttpExchange exchange) throws Exception {
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(exchange.getRequestMethod()), BASE.resolve(exchange.getRequestURI()));
        exchange.getRequestHeaders().forEach((name, values) -> {
            if (!name.equalsIgnoreCase("Host") && !name.equalsIgnoreCase("Content-Length")) {
                request.header(name, values.toArray());
            }
        });
        request.content(exchange.getRequestBody().readAllBytes());
        var response = API.get().perform(request).andReturn().getResponse();
        for (String name : response.getHeaderNames()) {
            if (!name.equalsIgnoreCase("Content-Length") && !name.equalsIgnoreCase("Transfer-Encoding")) {
                exchange.getResponseHeaders().put(name, new ArrayList<>(response.getHeaders(name)));
            }
        }
        respond(exchange, response.getStatus(), response.getContentAsByteArray());
    }

    private static void guarded(HttpExchange exchange, CheckedAction action) {
        try { action.run(); }
        catch (Throwable failure) {
            HTTP_FAILURE.compareAndSet(null, failure);
            try { respond(exchange, 500, "Controlled HTTP fixture failed".getBytes(StandardCharsets.UTF_8)); }
            catch (IOException ignored) { exchange.close(); }
        }
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (var output = exchange.getResponseBody()) { output.write(body); }
    }

    @FunctionalInterface
    private interface CheckedAction { void run() throws Exception; }
}
