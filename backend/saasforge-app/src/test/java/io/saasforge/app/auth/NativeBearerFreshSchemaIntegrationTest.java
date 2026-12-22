package io.saasforge.app.auth;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.verification.application.GrantAuthenticationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Runs the application's real bootstrap, IAM, session and authentication interceptor on fresh Flyway DDL. */
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class NativeBearerFreshSchemaIntegrationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private GrantAuthenticationService grants;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.verification.code-secret", () -> "fresh-schema-test-verification-secret-at-least-32-bytes");
        registry.add("saasforge.verification.grant.secret", () -> "fresh-schema-test-grant-secret-at-least-32-bytes");
        registry.add("saasforge.credential.keyring.active-version", () -> "native-test");
        registry.add("saasforge.credential.keyring.keys.native-test", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("saasforge.bootstrap.admin.enabled", () -> "true");
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "fresh-schema-test-password");
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "native-bearer-schema-test");
    }

    @Test
    void administratorLoginBearerReachesMeAfterRealGrantProbeAndRejectsForgedScope() throws Exception {
        String token = login().path("accessToken").asText();
        assertThat(token).isNotBlank();
        assertThat(jdbc.queryForObject("select count(*) from verification_grant", Long.class)).isZero();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)
                        .header("X-App-Id", "999").header("X-Tenant-Id", "999")
                        .param("appId", "999").param("tenantId", "999"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.app.appId").value("1"))
                .andExpect(jsonPath("$.data.tenant.tenantId").value("1"));
        assertThat(grants.supports(token)).isFalse();
        mvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer invalid-login-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nativeCredentialViewsUseTheLiveSessionAndKeepOwnersAndSecretsSeparate() throws Exception {
        var session = login();
        String token = "Bearer " + session.path("accessToken").asText();
        String appPath = "/api/v1/app-credentials";
        String platformPath = "/api/v1/platform-credentials";
        String tenantPath = "/api/v1/credentials";
        String fixture = """
                {"code":"native-api-fixture","name":"Native fixture","material":{"kind":"CLOUD_ACCESS_KEY",
                 "vendor":"ALIYUN","accessKeyId":"synthetic-native-api-id","secretAccessKey":"synthetic-native-api-key",
                 "sessionToken":"synthetic-native-api-sts","expiresAt":"2037-01-01T00:00:00Z"}}
                """;
        mvc.perform(post(appPath).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(fixture.replace("2037-01-01T00:00:00Z", "synthetic-invalid-expiry")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("凭据请求格式无效"));
        var create = mvc.perform(post(appPath).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(fixture))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.cloudVendor").value("ALIYUN"))
                .andExpect(jsonPath("$.data.expiresAt").value("2037-01-01 08:00:00"))
                .andReturn().getResponse().getContentAsString();
        String id = json.readTree(create).path("data").path("id").asText();
        assertThat(create).doesNotContain("synthetic-native-api");
        var versions = mvc.perform(get(appPath + "/" + id + "/versions").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].materialFacts.cloudVendor").value("ALIYUN"))
                .andReturn().getResponse().getContentAsString();
        assertThat(versions).doesNotContain("synthetic-native-api");
        mvc.perform(get(platformPath + "/" + id).header("Authorization", token)).andExpect(status().isNotFound());
        mvc.perform(get(tenantPath + "/" + id).header("Authorization", token)).andExpect(status().isNotFound());
        String platform = mvc.perform(post(platformPath).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"code":"native-api-fixture","name":"Platform fixture","material":{"kind":"ROCKETMQ_ACL",
                                 "accessKey":"synthetic-platform-acl-id","secretKey":"synthetic-platform-acl-key"}}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.kind").value("ROCKETMQ_ACL"))
                .andReturn().getResponse().getContentAsString();
        String platformId = json.readTree(platform).path("data").path("id").asText();
        assertThat(platform).doesNotContain("synthetic-platform-acl");
        assertThat(platformId).isNotEqualTo(id);
        mvc.perform(get(appPath + "/" + platformId).header("Authorization", token)).andExpect(status().isNotFound());
        mvc.perform(post(tenantPath).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(fixture))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.cloudVendor").value("ALIYUN"));
        mvc.perform(get(appPath).header("Authorization", token).param("cloudVendor", "TENCENT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(appPath).header("Authorization", token).param("cloudVendor", "ALIYUN").param("appId", "2"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(appPath).header("Authorization", token).param("cloudVendor", "ALIYUN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value(id));
        assertThat(jdbc.queryForMap("""
                select owner_scope, app_id, tenant_id, created_by_type, created_by_id,
                    expires_at = timestamptz '2037-01-01 00:00:00+00' as exact_expiry
                from credential where id=?
                """, Long.valueOf(id))).containsEntry("owner_scope", "APP").containsEntry("app_id", 1L)
                .containsEntry("tenant_id", null).containsEntry("created_by_type", "SYS_USER")
                .containsEntry("exact_expiry", true)
                .containsEntry("created_by_id", jdbc.queryForObject("select id from sys_user where username='admin'", Long.class));
        String logout = json.writeValueAsString(java.util.Map.of(
                "refreshToken", session.path("refreshToken").asText(), "clientCode", "platform-admin-web"));
        mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content(logout))
                .andExpect(status().isOk());
        mvc.perform(get(appPath + "/" + id).header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    private JsonNode login() throws Exception {
        var login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"clientCode":"platform-admin-web","account":"admin","password":"fresh-schema-test-password"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true)).andReturn();
        return json.readTree(login.getResponse().getContentAsString()).path("data");
    }
}
