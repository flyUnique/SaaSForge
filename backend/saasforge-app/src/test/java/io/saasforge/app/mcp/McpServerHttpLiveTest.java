package io.saasforge.app.mcp;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = {SaaSForgeApplication.class, McpServerHttpLiveTest.LocalTools.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.scheduled-task.bootstrap-enabled=false", "spring.main.keep-alive=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class McpServerHttpLiveTest {

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final String PASSWORD = "Synthetic-" + UUID.randomUUID();
    private static final String PLATFORM_CLIENT = "platform-admin-web";
    private static final String MCP_PERMISSION = "mcp:tool:add";
    private static final Map<String, Object> ADD = Map.of("name", "saasforge_add", "arguments", Map.of("a", 17, "b", 25));
    private static final JsonMapper JSON = new JsonMapper();

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.enabled", () -> true);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "mcp-server-live-test");
    }

    @Test
    void composesNamedServersAndAppliesChangesToDiscoveryAndInvocation() throws Exception {
        String admin = bearer(login("admin", PLATFORM_CLIENT));
        var tools = get("/api/v1/mcp-servers/tools", admin, 200).path("data");
        assertThat(tools).hasSize(2);
        assertThat(tools.at("/0/name").asText()).isEqualTo("saasforge_add");
        assertThat(tools.at("/0/title").isNull()).isTrue();
        assertThat(tools.at("/1/name").asText()).isEqualTo("test_echo");
        String management = "/api/v1/mcp-servers";
        var sandbox = post(management, admin, Map.of("code", "sandbox", "name", "Sandbox", "enabled", true,
                "toolNames", List.of("saasforge_add")), 200).path("data");
        assertThat(sandbox.path("endpointPath").asText()).isEqualTo("/api/v1/mcp/sandbox");
        assertThat(sandbox.path("version").isString()).isTrue();
        assertThat(post("/api/v1/mcp/sandbox", admin, request("initialize", Map.of("protocolVersion", "2025-06-18",
                "capabilities", Map.of(), "clientInfo", Map.of("name", "test", "version", "1"))), 200)
                .at("/result/serverInfo/name").asText()).isEqualTo("sandbox");
        Map<String, Object> empty = Map.of("code", "empty", "name", "Empty", "enabled", true, "toolNames", List.of());
        post(management, admin, empty, 200);
        post(management, admin, Map.of("code", "echo", "name", "Echo", "enabled", true,
                "toolNames", List.of("test_echo")), 200);
        assertThat(post(management, admin, empty, 409).path("code").asText()).isEqualTo("MCP_SERVER_CODE_IN_USE");
        post(management, admin, Map.of("code", "invalid", "name", "Invalid", "enabled", true,
                "toolNames", List.of("unknown-tool")), 400);
        post(management, admin, Map.of("code", "forged", "name", "Forged", "enabled", true,
                "toolNames", List.of(), "createdBy", "999", "tenantId", "999"), 400);
        assertThat(get(management + "?toolName=saasforge_add", admin, 200).at("/data/items/0/code").asText())
                .isEqualTo("sandbox");
        assertThat(post("/api/v1/mcp/sandbox", admin, request("tools/list", Map.of()), 200)
                .at("/result/tools/0/name").asText()).isEqualTo("saasforge_add");
        assertThat(post("/api/v1/mcp/sandbox", admin, request("tools/call", ADD), 200)
                .at("/result/structuredContent/sum").asInt()).isEqualTo(42);
        delete(management + "/" + sandbox.path("id").asText() + "?version=0", admin, 409);
        assertThat(post("/api/v1/mcp/empty", admin, request("tools/list", Map.of()), 200)
                .at("/result/tools").isEmpty()).isTrue();
        assertThat(post("/api/v1/mcp/empty", admin, request("tools/call", ADD), 200)
                .at("/error/message").asText()).isEqualTo("Tool unavailable");
        assertThat(post("/api/v1/mcp/echo", admin, request("tools/list", Map.of()), 200)
                .at("/result/tools/0/name").asText()).isEqualTo("test_echo");
        var echo = request("tools/call", Map.of("name", "test_echo", "arguments", Map.of("value", "synthetic")));
        assertThat(post("/api/v1/mcp/echo", admin, echo, 200).at("/result/structuredContent/value").asText())
                .isEqualTo("synthetic");
        assertThat(post("/api/v1/mcp/sandbox", admin, echo, 200).at("/error/message").asText())
                .isEqualTo("Tool unavailable");
        assertThat(post("/api/v1/mcp", admin, echo, 200).at("/error/message").asText()).isEqualTo("Tool unavailable");

        String managedSandbox = management + "/" + sandbox.path("id").asText();
        var update = put(managedSandbox, admin, Map.of("version", sandbox.path("version").asText(),
                "name", "Sandbox", "enabled", true, "toolNames", List.of()), 200).path("data");
        assertThat(put(managedSandbox, admin, Map.of("version", sandbox.path("version").asText(),
                "name", "Stale write", "enabled", true, "toolNames", List.of("saasforge_add")), 409).path("code").asText())
                .isEqualTo("MCP_SERVER_VERSION_CONFLICT");
        assertThat(jdbc.queryForMap("select created_by,updated_by,version_no from mcp_server where server_code='sandbox'"))
                .containsEntry("created_by", 1L).containsEntry("updated_by", 1L).containsEntry("version_no", 1L);
        assertThat(post("/api/v1/mcp/sandbox", admin, request("tools/list", Map.of()), 200)
                .at("/result/tools").isEmpty()).isTrue();
        assertThat(post("/api/v1/mcp/sandbox", admin, request("tools/call", ADD), 200)
                .at("/error/message").asText()).isEqualTo("Tool unavailable");
        var disabled = put(managedSandbox, admin, Map.of("version", update.path("version").asText(),
                "name", "Sandbox", "enabled", false, "toolNames", List.of("saasforge_add")), 200).path("data");
        post("/api/v1/mcp/sandbox", admin, request("tools/call", ADD), 404);
        delete(managedSandbox + "?version=1", admin, 409);
        delete(managedSandbox + "?version=" + disabled.path("version").asText(), admin, 200);
        assertThat(jdbc.queryForObject("select count(*) from mcp_server_tool where server_id=?", Long.class,
                sandbox.path("id").asLong())).isZero();
        assertThat(jdbc.queryForList("""
                select action from mcp_server_action where server_id=? and actor_id=1 order by version_no
                """, String.class, sandbox.path("id").asLong())).containsExactly("CREATE", "RECONFIGURE", "DISABLE", "DELETE");
        var recreated = post(management, admin, Map.of("code", "sandbox", "name", "Recreated", "enabled", true,
                "toolNames", List.of()), 200).path("data");
        assertThat(recreated.path("id").asText()).isNotEqualTo(sandbox.path("id").asText());
        delete(managedSandbox + "?version=0", admin, 404);
        assertCanAdd(admin);
    }

    @Test
    void discoversAndCallsWithRealBearerAndApiKeyAndRechecksAppTenantAndGrants() throws Exception {
        String admin = bearer(login("admin", PLATFORM_CLIENT));
        String account = "mcp-live-caller";
        long userId = Long.parseLong(post("/api/v1/iam/users", admin,
                Map.of("userType", "INTERNAL", "username", account, "password", PASSWORD, "displayName", "MCP live caller"),
                200).path("data").path("userId").asText());
        String caller = bearer(login(account, PLATFORM_CLIENT));
        String management = "/api/v1/mcp-servers";
        String scopedPath = "/api/v1/mcp/isolated";
        Map<String, Object> scopedServer = Map.of("code", "isolated", "name", "Tenant A", "enabled", true,
                "toolNames", List.of("saasforge_add"));
        String serverId = post(management, admin, scopedServer, 200).at("/data/id").asText();
        get(management, caller, 403);
        assertThat(post(scopedPath, caller, request("tools/list", Map.of()), 200).at("/result/tools").isEmpty()).isTrue();
        assertHidden(caller);

        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values (900101,1,'MCP_LIVE_CALLER','MCP live caller','INTERNAL','ACTIVE',now(),now())
                """);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (900102,1,?,900101,now())", userId);
        grant(900104L, "iam:api-key:self-create");
        replaceMcpGrant(admin, true);
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values (900105,1,'iam','ALL',now(),now()) on conflict do nothing
                """);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select 900106,1,900101,id,now() from sys_data_scope
                where tenant_id=1 and resource_code='iam' and scope_type='ALL'
                """);

        assertThat(rpc(caller, "initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "saasforge-integration-test", "version", "1")))
                .path("result").path("protocolVersion").asText()).isEqualTo("2025-06-18");
        post("/api/v1/mcp", caller, Map.of("jsonrpc", "2.0", "method", "notifications/initialized"), 202);
        assertCanAdd(caller);

        String key = key(caller, List.of(MCP_PERMISSION));
        assertCanAdd(key);
        assertThat(post(scopedPath, key, request("tools/call", ADD), 200).at("/result/structuredContent/sum").asInt())
                .isEqualTo(42);
        get(management, key, 403);
        verifySdkClient(key);
        verifySdkClient(key, scopedPath);
        assertHidden(key(admin, List.of()));

        jdbc.update("""
                insert into sys_app(id,app_code,app_name,app_type,status,created_at,updated_at)
                values (900110,'mcp-test-b','MCP test B','BUSINESS','ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status)
                values (900111,900110,'mcp-test-client-b','MCP test client B','ADMIN_WEB','ACTIVE')
                """);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values (900112,1,900110,'ACTIVE',now(),now(),now())
                """);
        String appB = bearer(login(account, "mcp-test-client-b"));
        post(scopedPath, appB, request("tools/list", Map.of()), 404);
        grant(900114L, "mcp:server:read");
        grant(900115L, "mcp:server:manage");
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values (900116,1,'mcp:server','ALL',now(),now())
                """);
        jdbc.update("insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at) values (900117,1,900101,900116,now())");
        assertThat(get(management, appB, 200).at("/data/items").isEmpty()).isTrue();
        put(management + "/" + serverId, appB, Map.of("version", "0", "name", "Wrong owner", "enabled", false,
                "toolNames", List.of()), 404);
        delete(management + "/" + serverId + "?version=0", appB, 404);
        post(management, appB, Map.of("code", "isolated", "name", "App B", "enabled", true, "toolNames", List.of()), 200);
        assertThat(post(scopedPath, appB, request("tools/list", Map.of()), 200).at("/result/tools").isEmpty()).isTrue();
        assertThat(post(scopedPath, caller, request("tools/list", Map.of()), 200).at("/result/tools/0/name").asText())
                .isEqualTo("saasforge_add");
        assertCanAdd(appB); // The same tenant currently holds the explicit GLOBAL grant in both Apps.
        String appBKey = key(appB, List.of(MCP_PERMISSION));
        assertCanAdd(appBKey);
        jdbc.update("""
                insert into sys_permission(id,tenant_id,app_id,metadata_scope,permission_code,permission_name,
                    permission_type,resource_code,action_code,status,api_key_enabled,api_key_risk_level,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                select 900113,null,900110,'APP',permission_code,permission_name,permission_type,resource_code,
                    action_code,'ACTIVE',false,'FORBIDDEN',now(),now(),'SYSTEM','test:mcp','SYSTEM','test:mcp',0
                from sys_permission where metadata_scope='GLOBAL' and permission_code='mcp:tool:add'
                """);
        assertCanAdd(appB);
        assertHidden(appBKey);
        assertCanAdd(key);
        jdbc.update("""
                update sys_permission set status='DISABLED',version_no=1,updated_at=now()
                where id=900113
                """);
        assertHidden(appB);
        assertCanAdd(caller);
        jdbc.update("update sys_app set status='DISABLED' where id=900110");
        post("/api/v1/mcp", appB, request("tools/list", Map.of()), 403);
        assertCanAdd(caller);

        jdbc.update("""
                insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at)
                values (900120,'mcp-test-tenant','MCP test tenant','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now())
                """);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values (900121,900120,1,'ACTIVE',now(),now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values (900122,?,900120,'ACTIVE',now(),now())
                """, userId);
        String selection = login(account, PLATFORM_CLIENT).path("selectionToken").asText();
        String tenantB = bearer(post("/api/v1/auth/tenant-selection", null,
                Map.of("clientCode", PLATFORM_CLIENT, "selectionToken", selection, "tenantId", "900120"), 200).path("data"));
        assertHidden(tenantB);
        post(scopedPath, tenantB, request("tools/call", ADD), 404);

        replaceMcpGrant(admin, false);
        assertHidden(caller);
        assertHidden(key);
        assertThat(post(scopedPath, key, request("tools/call", ADD), 200).at("/error/message").asText())
                .isEqualTo("Tool unavailable");
    }

    private void replaceMcpGrant(String admin, boolean grant) throws Exception {
        String role = "/api/v1/iam/roles/900101";
        String area = "PLATFORM_CONFIG";
        var snapshot = get(role + "/menu-permissions?area=" + area, admin, 200).path("data");
        String revision = snapshot.path("revision").asText();
        assertThat(revision).isNotBlank();
        String toolId = snapshot.path("permissions").valueStream()
                .filter(permission -> MCP_PERMISSION.equals(permission.path("permissionCode").asText()))
                .map(permission -> permission.path("permissionId").asText())
                .findFirst().orElseThrow();
        var existing = snapshot.path("permissionIds").valueStream().map(JsonNode::asText).toList();
        var desired = new ArrayList<>(existing);
        if (grant) {
            assertThat(existing).doesNotContain(toolId);
            desired.add(toolId);
        } else {
            assertThat(desired.remove(toolId)).isTrue();
        }
        post(role + "/permissions", admin,
                Map.of("area", area, "permissionIds", desired, "expectedRevision", revision), 200);
        assertThat(post(role + "/permissions", admin,
                Map.of("area", area, "permissionIds", existing, "expectedRevision", revision), 409)
                .path("code").asText()).isEqualTo("IAM_ROLE_PERMISSIONS_CHANGED");
    }

    private void verifySdkClient(String credential) {
        verifySdkClient(credential, "/api/v1/mcp");
    }

    private void verifySdkClient(String credential, String path) {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port)
                .endpoint(path)
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", credential))
                .supportedProtocolVersions(List.of("2025-06-18"))
                .build();
        try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(5)).build()) {
            assertThat(client.initialize().protocolVersion()).isEqualTo("2025-06-18");
            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name).containsExactly("saasforge_add");
            var result = client.callTool(new McpSchema.CallToolRequest("saasforge_add", Map.of("a", -9, "b", 51)));
            assertThat(JSON.valueToTree(result.structuredContent()).path("sum").asInt()).isEqualTo(42);
        }
    }

    private void assertCanAdd(String credential) throws Exception {
        assertThat(rpc(credential, "tools/list", Map.of()).path("result").path("tools").path(0).path("name").asText())
                .isEqualTo("saasforge_add");
        assertThat(rpc(credential, "tools/call", ADD).path("result").path("structuredContent").path("sum").asInt())
                .isEqualTo(42);
    }

    private void assertHidden(String credential) throws Exception {
        assertThat(rpc(credential, "tools/list", Map.of()).path("result").path("tools").isEmpty()).isTrue();
        assertThat(rpc(credential, "tools/call", ADD).path("error").path("message").asText()).isEqualTo("Tool unavailable");
    }

    private void grant(long id, String permission) {
        assertThat(jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select ?,1,900101,id,now() from sys_permission where metadata_scope='GLOBAL' and permission_code=?
                """, id, permission)).isEqualTo(1);
    }

    private JsonNode login(String account, String clientCode) throws Exception {
        return post("/api/v1/auth/login", null, Map.of("clientCode", clientCode, "account", account, "password", PASSWORD),
                200).path("data");
    }

    private static String bearer(JsonNode login) {
        String token = login.path("accessToken").asText();
        assertThat(token.isBlank()).isFalse();
        return "Bearer " + token;
    }

    private String key(String authorization, List<String> permissions) throws Exception {
        String raw = post("/api/v1/security/api-keys", authorization, Map.of("keyName", "MCP test key",
                "keyType", "SHORT_TERM", "permissionCodes", permissions, "expiresAt", Instant.now().plusSeconds(600).toString()),
                200).path("data").path("rawApiKey").asText();
        assertThat(raw.isBlank()).isFalse();
        return "ApiKey " + raw;
    }

    private JsonNode rpc(String credential, String method, Map<String, Object> params) throws Exception {
        return post("/api/v1/mcp", credential, request(method, params), 200);
    }

    private static Map<String, Object> request(String method, Map<String, Object> params) {
        return Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params);
    }

    private JsonNode post(String path, String credential, Map<String, Object> body, int expectedStatus) throws Exception {
        return send("POST", path, credential, body, expectedStatus);
    }

    private JsonNode put(String path, String credential, Map<String, Object> body, int expectedStatus) throws Exception {
        return send("PUT", path, credential, body, expectedStatus);
    }

    private JsonNode get(String path, String credential, int expectedStatus) throws Exception {
        return send("GET", path, credential, null, expectedStatus);
    }

    private void delete(String path, String credential, int expectedStatus) throws Exception {
        send("DELETE", path, credential, null, expectedStatus);
    }

    private JsonNode send(String method, String path, String credential, Map<String, Object> body, int expectedStatus)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (path.equals("/api/v1/mcp") || path.startsWith("/api/v1/mcp/")) {
            request.header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18");
        }
        if (credential != null) {
            request.header("Authorization", credential);
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expectedStatus);
        return response.body().isEmpty() ? JSON.createObjectNode() : JSON.readTree(response.body());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LocalTools {
        @Bean
        McpTool echoTool() {
            Map<String, Object> schema = Map.of("type", "object", "properties", Map.of("value", Map.of("type", "string")),
                    "required", List.of("value"));
            var descriptor = McpSchema.Tool.builder("test_echo", schema).outputSchema(schema).build();
            var access = new McpTool.Access(MCP_PERMISSION, "mcp:tool", null, Set.of(AuthenticationMethod.BEARER));
            return new McpTool() {
                @Override
                public McpSchema.Tool descriptor() {
                    return descriptor;
                }

                @Override
                public Access access() {
                    return access;
                }

                @Override
                public Map<String, Object> execute(SecurityContext caller, Map<String, Object> arguments) {
                    return Map.of("value", arguments.get("value"));
                }
            };
        }
    }
}
