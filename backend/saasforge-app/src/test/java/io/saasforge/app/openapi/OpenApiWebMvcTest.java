package io.saasforge.app.openapi;

import com.zaxxer.hikari.HikariDataSource;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Verify the published contract with the full application and its actual persistence assembly.
@SpringBootTest(properties = {
        "saasforge.auth.token-secret=openapi-test-secret-with-enough-length",
        "saasforge.auth.token-ttl=30m",
        "saasforge.redis.enabled=false",
        "saasforge.messaging.enabled=false",
        "saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.credential.keyring.active-version=v1",
        "saasforge.credential.keyring.keys.v1=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
})
@AutoConfigureMockMvc
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OpenApiWebMvcTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @AfterAll
    static void closeApplicationBeforeDatabase(@Autowired ConfigurableApplicationContext context) {
        assertThat(DATABASE.isRunning()).isTrue();
        var pool = context.getBean(HikariDataSource.class);
        // Stop the application and its scheduled work while Testcontainers still owns a running database.
        new TestContextManager(OpenApiWebMvcTest.class).getTestContext()
                .markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
        assertThat(pool.isClosed()).isTrue();
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MetadataOwnerAuthorizationPort metadataOwnerAuthorization;

    @Test
    void agentLifecycleUsesIndependentVersionImpactAndReceiptSchemas() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn();
        var document = new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsString());
        var schemas = document.path("components").path("schemas");
        var paths = document.path("paths");
        for (String resource : java.util.List.of("definitions", "capabilities", "aliases", "mcp")) {
            String base = "/api/v1/agent-lifecycle/" + resource;
            String target = base + "/{resourceId}/";
            boolean versioned = resource.equals("definitions") || resource.equals("capabilities");
            if (versioned) {
                var versions = lifecycleResponse(schemas, paths.path(target + "versions").path("get"));
                var item = flowDocSchema(schemas, versions.path("items").path("items")).path("properties");
                assertThat(item.propertyNames()).containsExactlyInAnyOrder(
                        "versionId", "version", "status", "versionNo", "executionTarget", "contentHash");
                assertThat(item.path("versionId").path("type").asString()).isEqualTo("string");
            }
            var impact = lifecycleResponse(schemas, paths.path(target + "impact").path("get"));
            assertThat(impact.propertyNames()).contains("allowed", "blockingTotal", "inFlightTotal", "hasOtherImpact");
            var dependency = flowDocSchema(schemas, impact.path("items").path("items")).path("properties");
            assertThat(dependency.propertyNames()).containsExactlyInAnyOrder(
                    "type", "id", "status", "direct", "blocking", "inFlight");
            var receipt = lifecycleResponse(schemas, paths.path(base + "/operations/{idempotencyKey}").path("get"));
            assertThat(receipt.propertyNames()).containsExactlyInAnyOrder("operationId", "idempotencyKey", "action",
                    "metadataScope", "resourceType", "resourceId", "versionId", "status", "versionNo", "occurredAt");
            var actions = versioned ? java.util.List.of("retire", "security-retire", "abandon", "delete")
                    : java.util.List.of(resource.equals("aliases") ? "unbind" : "delete");
            for (String action : actions) {
                var operation = paths.path(target + action).path("post");
                assertThat(lifecycleResponse(schemas, operation)).isEqualTo(receipt);
                var request = operation.path("requestBody").path("content").path("application/json").path("schema");
                var fields = flowDocSchema(schemas, request).path("properties");
                assertThat(fields.propertyNames()).containsExactlyInAnyOrder(
                        "metadataScope", "versionId", "expectedVersionNo", "reason", "idempotencyKey");
                assertThat(fields.path("expectedVersionNo").path("type").asString()).isEqualTo("string");
                assertThat(fields.path("reason").path("maxLength").asInt()).isEqualTo(1000);
            }
        }
    }

    private static tools.jackson.databind.JsonNode lifecycleResponse(
            tools.jackson.databind.JsonNode schemas, tools.jackson.databind.JsonNode operation) {
        var content = operation.path("responses").path("200").path("content");
        var media = content.properties().iterator().next().getValue();
        var envelope = flowDocSchema(schemas, media.path("schema"));
        return flowDocSchema(schemas, envelope.path("properties").path("data")).path("properties");
    }

    @Test
    void skillLifecycleHasTypedInputsAndAnIndependentReceiptSchema() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn();
        var document = new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsString());
        var schemas = document.path("components").path("schemas");
        var prefix = "/api/v1/agent-skills/{definitionId}/";
        for (String path : java.util.List.of("releases/{releaseId}/abandon", "releases/{releaseId}/retire", "releases/{releaseId}/security-retire", "delete-empty")) {
            var operation = document.path("paths").path(prefix + path).path("post");
            var schema = operation.path("requestBody").path("content").path("application/json").path("schema");
            var fields = flowDocSchema(schemas, schema).path("properties");
            assertThat(fields.propertyNames()).containsExactlyInAnyOrder(
                    "metadataScope", "expectedVersionNo", "reason", "idempotencyKey");
            assertThat(fields.path("reason").path("maxLength").asInt()).isEqualTo(1000);
            assertThat(fields.path("expectedVersionNo").path("type").asString()).isEqualTo("string");
        }
        var receipt = schemas.path("SkillOperationResponse").path("properties");
        assertThat(receipt.path("operationId").path("type").asString()).isEqualTo("string");
        assertThat(receipt.path("versionNo").path("type").asString()).isEqualTo("string");
        assertThat(receipt.propertyNames()).doesNotContain("reason", "impactSnapshot", "requestHash");
    }

    @Test
    void toolFlowPathsAndStringIdsHaveUnambiguousPreviewSchemas() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn();
        var document = new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsString());
        var paths = document.path("paths");
        org.assertj.core.api.Assertions.assertThat(paths.has("/api/v1/file-parsing/requests/{requestId}/flows/{flowId}/nodes")).isTrue();
        org.assertj.core.api.Assertions.assertThat(paths.has("/api/v1/file-parsing/debug/runs/{runId}/cases/{runCaseId}/flows/{flowId}/nodes")).isTrue();
        var schemas = document.path("components").path("schemas");
        org.assertj.core.api.Assertions.assertThat(schemas.path("FlowNodeView").path("properties").path("nodeId").path("type").asString()).isEqualTo("string");
        var operation = paths.path("/api/v1/file-parsing/profiles/{profileCode}/draft/tool-flows/{stageCode}/preview").path("post");
        org.assertj.core.api.Assertions.assertThat(operation.isObject()).isTrue();
        var content = operation.path("responses").path("200").path("content");
        tools.jackson.databind.JsonNode envelope = null;
        for (var entry : content.properties()) {
            envelope = flowDocSchema(schemas, entry.getValue().path("schema"));
            break;
        }
        org.assertj.core.api.Assertions.assertThat(envelope).isNotNull();
        var outer = flowDocSchema(schemas, envelope.path("properties").path("data"));
        org.assertj.core.api.Assertions.assertThat(outer.path("properties").path("profileVersionId").path("type").asString()).isEqualTo("string");
        var compiled = flowDocSchema(schemas, outer.path("properties").path("preview"));
        org.assertj.core.api.Assertions.assertThat(compiled.path("properties").has("stageContract")).isTrue();
        org.assertj.core.api.Assertions.assertThat(compiled.path("properties").has("plan")).isTrue();
    }

    private static tools.jackson.databind.JsonNode flowDocSchema(tools.jackson.databind.JsonNode schemas, tools.jackson.databind.JsonNode value) {
        for (int i = 0; value.has("$ref") && i < 8; i++) {
            String reference = value.path("$ref").asString();
            value = schemas.path(reference.substring(reference.lastIndexOf('/') + 1));
        }
        return value;
    }

    private static final String REMOVED_TENANT_HEADER = "X-" + "Tenant-Id";

    private static final String REMOVED_ADMIN_API_PREFIX = "/" + "admin-api/";
    private static final String REMOVED_MINIAPP_API_PREFIX = "/" + "miniapp-api/";
    private static final String REMOVED_PASSWORD_LOGIN = "/api/v1/auth/password/" + "login";
    private static final String REMOVED_PASSWORD_REGISTER = "/api/v1/auth/password/" + "register";
    private static final String REMOVED_USERS_ME = "/api/v1/users/" + "me";
    private static final String REMOVED_PASSWORD_RESET = "/api/v1/auth/password/" + "reset";

    @BeforeEach
    void ownerAuthorityMustNotExecuteInTheSchemaOnlyContext() {
        doThrow(new IllegalStateException("OpenAPI schema fixture cannot authorize native metadata actions"))
                .when(metadataOwnerAuthorization).requireAllowed(any(), any(), anyString());
        doThrow(new IllegalStateException("OpenAPI schema fixture cannot authorize native metadata data scopes"))
                .when(metadataOwnerAuthorization).hasDataScope(any(), any(), anyString(), any());
    }

    @AfterEach
    void schemaGenerationDoesNotInvokeNativeOwnerAuthority() {
        verifyNoInteractions(metadataOwnerAuthorization);
    }

    @Test
    void exposesCurrentExchangeOwnershipAndAllowedSubset() throws Exception {
        mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.CreateDataSourceRequest.properties.scope").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.CreateQueryRequest.properties.scope").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.ExchangeCreateTemplateRequest.properties.scope").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.CreateDataSourceRequest.properties.metadataScope.enum")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("APP", "TENANT")))
                .andExpect(jsonPath("$.components.schemas.CreateQueryRequest.properties.metadataScope.enum")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("APP", "TENANT")))
                .andExpect(jsonPath("$.components.schemas.ExchangeCreateTemplateRequest.properties.metadataScope.enum")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("APP", "TENANT")))
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/templates'].post.requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ExchangeCreateTemplateRequest"));
    }

    @Test
    void exposesV1ApiDocumentWithoutBearerToken() throws Exception {
        mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists())
                .andExpect(jsonPath("$.info.title").value("SaaSForge API"))
                .andExpect(jsonPath("$.components.securitySchemes.tenantHeader").doesNotExist())
                .andExpect(jsonPath("$.components.securitySchemes.apiKeyAuth.name").value("X-Api-Key"))
                .andExpect(jsonPath("$.components.securitySchemes.asyncJobWritebackAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths['/api/v1/auth/external/{provider}/start'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/external/{provider}/start'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/external/{provider}/callback/{attemptCode}'].get.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/external/{provider}/exchange'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/bootstrap'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/bootstrap'].get.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login-verifications'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/login-verifications'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/otp-login'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/auth/otp-login'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/tenant-selection'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/tenants'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/tenants'].get.security[1]").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/tenant'].put.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/tenant'].put.security[1]").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.LoginRequest.properties.tenantId").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/me'].get.security[1].apiKeyAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/name-checks']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customer/auth/wechat-login']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customer/auth/login-verifications']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customer/auth/otp-login']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customer/auth/me']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customers']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customers/{customerId}']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customers/{customerId}/editable-profile']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customers/{customerId}/profile']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/password'].put.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/auth/password'].put.security[1]").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/refresh'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/verifications/email/challenges'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/verifications/email/challenges'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.VerificationChallengeResult.properties.challengeId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.VerificationChallengeResult.properties.channel.type")
                        .value("string"))
                .andExpect(jsonPath("$.paths['/api/v1/iam/users'].post.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/iam/users'].post.security[1]").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/iam/employees'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/employees'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/employees/{userId}'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/employees/{userId}'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/employees/{userId}'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/employees'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/permissions'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/menu-permissions'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/menu-permissions'].get.security[1]").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/menu-permissions'].get.parameters[?(@.name == 'area')].required")
                        .value(org.hamcrest.Matchers.contains(true)))
                .andExpect(jsonPath("$.paths['/api/v1/iam/data-scopes'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/data-scopes'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/roles/{roleId}/data-scopes'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/org-members/switch'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/org-units/{orgId}'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}/users'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}/users'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}/users/{userId}'].delete").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/tenants/{tenantId}/user-candidates'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/iam/apps'].get").exists())
                .andExpect(jsonPath("$.paths['" + REMOVED_PASSWORD_LOGIN + "']").doesNotExist())
                .andExpect(jsonPath("$.paths['" + REMOVED_PASSWORD_REGISTER + "']").doesNotExist())
                .andExpect(jsonPath("$.paths['" + REMOVED_USERS_ME + "']").doesNotExist())
                .andExpect(jsonPath("$.paths['" + REMOVED_PASSWORD_RESET + "']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/async-jobs/{jobId}'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/async-jobs/{jobId}'].get.security[1].apiKeyAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/async-jobs/{jobId}/progress'].patch.security[2].asyncJobWritebackAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/tool-completions/managed-functions/{nativeId}'].put.security[0].asyncJobWritebackAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/tool-completions/managed-functions/{nativeId}'].put.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs/{jobId}'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs/{jobId}'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview-jobs/{jobId}'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/contracts/templates/{templateId}/versions/{versionId}/preview']")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-retention/targets'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/data-retention/runs'].post.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-retention/runs'].post.security[1]").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.StartRunResponse.properties.jobId.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.DataRetentionHoldResponse.properties.id.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.DataRetentionHoldResponse.properties.tenantId.type")
                        .value("string"))
                .andExpect(jsonPath("$.paths['/api/v1/notifications/inbox'].get.security[0].bearerAuth").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/inbox'].get.security[0].tenantHeader")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/trigger-definitions'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/trigger-definitions'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/trigger-definitions'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/recipient-lookups'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/recipient-lookups'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.kind.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.code.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.schemaVersion.type")
                        .value("integer"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.outcome.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.kind.enum[0]")
                        .value("EVENT"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.kind.enum[1]")
                        .value("ACTION"))
                .andExpect(jsonPath("$.components.schemas.TriggerDefinitionResponse.properties.outcome.enum[0]")
                        .value("SUCCEEDED"))
                .andExpect(jsonPath("$.paths['/api/v1/notifications/event-rules'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/event-rules'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/event-rules/{ruleId}'].put.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/event-rules/{ruleId}/disable'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/notifications/event-rules/{ruleId}/enable'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerKind.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerCode.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerSchemaVersion.type")
                        .value("integer"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerOutcome.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerKind.enum[0]")
                        .value("EVENT"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerKind.enum[1]")
                        .value("ACTION"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.triggerOutcome.enum[0]")
                        .value("SUCCEEDED"))
                .andExpect(jsonPath("$.components.schemas.CreateEventRuleRequest.properties.eventType")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/security/api-keys'].get.security[1]").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/files']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/files/{fileCode}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/candidate']")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/reviews/accept']")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/reviews/reject']")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/retry'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/stages/{stageCode}/retry'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/{requestId}/cancel'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations/{invocationId}'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations/{invocationId}'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/ai/invocations/{invocationId}'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/file-parsing/requests/statuses'].get").exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestStatusView.properties.requestId.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestStatusView.properties.asyncJobId.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestStatusView.properties.versionNo.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.currentStageCode").exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.requestId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.asyncJobId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.versionNo.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.inputItemCount")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.artifacts")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.groups")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.issues")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.stageTimeline")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.FileParseRequestResponse.properties.activeCheckpointId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.FileParseCandidateResponse").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.AcceptFileParseReviewRequest").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.RejectFileParseReviewRequest").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/pdf/previews/generate']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/billing/coupon-templates']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/billing/coupon-templates/statistics']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/billing/coupon-templates/{templateId}']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/billing/coupon-templates/{templateId}/status']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/partner/suppliers']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/partner/supplier-tasks/{taskId}/assignment']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/partner/supplier-settlements/{settlementId}/settle']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/partner/supplier-workbench/tasks']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/orders']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/orders/{orderId}']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/orders/{orderId}/cancel']").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.OrderDetailResponse").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/miniapp/catalog/categories']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/miniapp/catalog/service-items']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/miniapp/catalog/service-items/{itemId}']").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.MiniappServiceItemResponse").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.MiniappServiceItemDetailResponse").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.MiniappCatalogCategoryResponse").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/data-sources'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/data-sources'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/data-sources'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/query-versions/{versionId}/preview'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/query-versions/{versionId}/preview'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/query-versions/{versionId}/preview'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/template-versions/{versionId}/download'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/template-versions/{versionId}/download'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/template-versions/{versionId}/download'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/export-jobs'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/export-jobs'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/export-jobs'].post.security[1].apiKeyAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/import-jobs'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/import-jobs'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/jobs/{jobId}'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/jobs/{jobId}'].get.security[1].apiKeyAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/jobs/{jobId}/retry'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/data-exchange/jobs/{jobId}/retry'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/published'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/published'].get.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/published'].get.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/published'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/query'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/query'].post.security[0].bearerAuth")
                        .isArray())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/query'].post.security[1]")
                        .doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/exports/csv'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/bi/dashboards/{dashboardCode}/exports/png-authorizations'].post")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.BiDashboardQueryRequest.properties.tenantId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.BiDashboardQueryRequest.properties.appId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.BiDashboardQueryRequest.properties.userId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.BiExportFileReference.properties.fileCode.type")
                        .value("string"))
                .andExpect(content().string(not(containsString(REMOVED_ADMIN_API_PREFIX))))
                .andExpect(content().string(not(containsString(REMOVED_MINIAPP_API_PREFIX))))
                .andExpect(content().string(not(containsString(REMOVED_TENANT_HEADER))));
    }

    @Test
    void documentsHttpProfileCasAsCanonicalString() throws Exception {
        var response=mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var tree=new tools.jackson.databind.json.JsonMapper().readTree(response);
        org.assertj.core.api.Assertions.assertThat(tree.path("components").path("schemas").path("ScheduleRequest").path("properties").path("httpEndpointProfileId").path("type").asText()).isEqualTo("string");
        for(String operation:java.util.List.of("put","post")) {
            String path=operation.equals("put")?"/api/v1/http-endpoint-profiles/{profileId}":"/api/v1/http-endpoint-profiles/{profileId}/activate";
            String ref=tree.path("paths").path(path).path(operation).path("requestBody").path("content").path("application/json").path("schema").path("$ref").asText();
            var schema=tree.path("components").path("schemas").path(ref.substring(ref.lastIndexOf('/')+1)).path("properties").path("versionNo");
            org.assertj.core.api.Assertions.assertThat(schema.path("type").asText()).isEqualTo("string");
            org.assertj.core.api.Assertions.assertThat(schema.path("pattern").asText()).isEqualTo("0|[1-9][0-9]*");
        }
        var paths=tree.path("paths");
        String mqVersion=paths.path("/api/v1/messaging/connections/{id}/disable").path("post").path("requestBody")
                .path("content").path("application/json").path("schema").path("$ref").asText();
        String httpVersion=paths.path("/api/v1/http-endpoint-profiles/{profileId}/activate").path("post").path("requestBody")
                .path("content").path("application/json").path("schema").path("$ref").asText();
        org.assertj.core.api.Assertions.assertThat(mqVersion).isNotBlank().isNotEqualTo(httpVersion);
        var mq=tree.path("components").path("schemas").path(mqVersion.substring(mqVersion.lastIndexOf('/')+1));
        org.assertj.core.api.Assertions.assertThat(mq.path("properties").path("versionNo").path("type").asText()).isEqualTo("string");
    }

    @Test
    void documentsLongValuesAsStringsForFrontendSafeIds() throws Exception {
        mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"jobId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"tenantId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"principalId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"userId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"targetOrgId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"roleId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"runId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"ownerId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"versionNo\":{\"type\":\"string\"")))
                .andExpect(jsonPath("$.components.schemas.IamUserResponse.properties.userId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.FileAssetResponse.properties.sizeBytes.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.VerificationChallengeResult.properties.challengeId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.GrantCreationResult.properties.grantId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.KycReviewRequest").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.KycReviewRecordSummaryResponse").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.KycReviewRecordDetailResponse").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.KycDocumentResponse").doesNotExist())
                .andExpect(content().string(containsString("\"versionId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"resourceId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"currentPublishedVersionId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"dashboardId\":{\"type\":\"string\"")))
                .andExpect(content().string(containsString("\"dashboardVersionId\":{\"type\":\"string\"")))
                .andExpect(jsonPath("$.components.schemas.AiInvocationView.properties.invocationId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.AiInvocationView.properties.asyncJobId.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.IamRoleMenuPermissionView.properties.revision.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.ReplaceRolePermissionsRequest.properties.expectedRevision.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.IamRoleMenuPermissionView.properties.permissionIds.items.type")
                        .value("string"))
                .andExpect(jsonPath("$.components.schemas.ReplaceRolePermissionsRequest.properties.area.enum")
                        .value(org.hamcrest.Matchers.contains("BUSINESS", "PLATFORM_CONFIG")));
    }

    @Test
    void documentsWorkflowTemplateRoutesWithoutPersistenceOrDispatchInternals() throws Exception {
        mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/templates/{flowCode}/drafts'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/templates/{flowCode}/versions/{version}'].get")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/templates/{flowCode}/versions/{version}'].put")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/templates/{flowCode}/versions/{version}/publish'].post")
                        .exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/templates/{flowCode}/versions/{version}/archive'].post")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateDraftRequest.properties.flowName")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateDraftRequest.properties.nodes")
                        .exists())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateDraftRequest.properties.tenantId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateDraftRequest.properties.flowCode")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateDraftRequest.properties.version")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.id")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.tenantId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.handlerName")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.beanName")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.tableName")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.columnName")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.bizType")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateNodeRequest.properties.bizId")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowTemplateResponse.properties.tenantId")
                        .doesNotExist());
    }

    @Test
    void documentsGraphFormRoutesWithoutClientControlledIdentity() throws Exception {
        mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/form'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/draft'].put").exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflows/runs/{runId}/nodes/{nodeRunId}/submit'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/workflow/instances/{instanceId}/nodes/{nodeKey}/form']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/customer/workflow/instances/{instanceId}/nodes/{nodeKey}/form']").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.SaveWorkflowRunFormDraftRequest.properties.clientRevision").exists())
                .andExpect(jsonPath("$.components.schemas.SaveWorkflowRunFormDraftRequest.properties.expectedVersionNo").exists())
                .andExpect(jsonPath("$.components.schemas.SaveWorkflowRunFormDraftRequest.properties.data").exists())
                .andExpect(jsonPath("$.components.schemas.SubmitWorkflowRunFormRequest.properties.selectedPorts").exists())
                .andExpect(jsonPath("$.components.schemas.SubmitWorkflowRunFormRequest.properties.expectedVersionNo").exists())
                .andExpect(jsonPath("$.components.schemas.WorkflowRunFormResponse.properties.runId.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.WorkflowRunFormResponse.properties.nodeRunId.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.SaveWorkflowFormDraftRequest").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.SubmitWorkflowFormRequest").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WorkflowFormResponse").doesNotExist());

        for (String schema : new String[]{"SaveWorkflowRunFormDraftRequest", "SubmitWorkflowRunFormRequest"}) {
            for (String field : new String[]{"tenantId", "appId", "customerId", "userId", "actorId",
                    "bizType", "bizId", "tableName", "handlerName"}) {
                mockMvc.perform(get("/v3/api-docs/v1"))
                        .andExpect(jsonPath("$.components.schemas." + schema + ".properties." + field).doesNotExist());
            }
        }
    }

    @Test
    void externalOnlyCapabilitiesDoNotPublishBuiltInManagementApis() throws Exception {
        var document = mockMvc.perform(get("/v3/api-docs/v1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var paths = new tools.jackson.databind.json.JsonMapper().readTree(document).path("paths");
        for (String path : paths.propertyNames()) {
            org.assertj.core.api.Assertions.assertThat(path)
                    .doesNotStartWith("/api/v1/agent-evaluations")
                    .doesNotStartWith("/api/v1/knowledge")
                    .doesNotStartWith("/api/v1/memories");
        }
    }

    @Test
    void mcpRequestsExposeOnlySupportedFieldsAndStageBeforePublication() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn();
        var document = new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsString());
        var schemas = document.path("components").path("schemas");
        var paths = document.path("paths");
        assertThat(schemas.path("CredentialBinding").path("properties").path("targetOrigin").path("type").asString())
                .isEqualTo("string");
        String base = "/api/v1/agent-mcp-connections";
        String connection = base + "/{connectionId}";
        assertThat(paths.has(connection + "/publish-tool")).isFalse();
        var stage = paths.path(connection + "/stage-tool").path("post");
        var body = stage.path("requestBody").path("content").path("application/json").path("schema");
        var fields = flowDocSchema(schemas, body).path("properties");
        assertThat(fields.propertyNames()).containsExactlyInAnyOrder("snapshotId", "toolName", "capabilityCode",
                "capabilityName", "capabilityVersion", "requiredPermissions", "riskLevel", "minimumApprovalMode",
                "idempotencyMode", "dataClassification", "timeoutMillis", "maxInputBytes", "maxOutputBytes");
        assertThat(fields.path("snapshotId").path("type").asString()).isEqualTo("string");
        var receipt = lifecycleResponse(schemas, stage);
        assertThat(receipt.propertyNames()).contains("capabilityVersionId", "capabilityCode", "status", "contentHash");
        assertThat(receipt.path("capabilityVersionId").path("type").asString()).isEqualTo("string");
        for (var operation : java.util.List.of(paths.path(base).path("post"), paths.path(connection).path("put"))) {
            var schema = operation.path("requestBody").path("content").path("application/json").path("schema");
            var request = flowDocSchema(schemas, schema).path("properties");
            assertThat(request.propertyNames()).contains("endpointUri", "credentialBindings", "egressPolicy")
                    .doesNotContain("tenantId", "appId", "actorId", "createdBy", "updatedBy");
            var itemSchema = request.path("credentialBindings").path("items");
            assertThat(itemSchema.path("$ref").asString()).isEqualTo("#/components/schemas/AgentMcpCredentialBindingRequest");
            var binding = flowDocSchema(schemas, itemSchema);
            assertThat(binding.path("properties").propertyNames()).containsExactlyInAnyOrder("header", "scheme", "credentialId");
        }
    }

    @Test
    void manualWorkflowAndSkillRetirementExposeDistinctPreviewsAndReceipts() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs/v1")).andExpect(status().isOk()).andReturn();
        var document = new tools.jackson.databind.json.JsonMapper().readTree(response.getResponse().getContentAsString());
        var schemas = document.path("components").path("schemas");
        var paths = document.path("paths");
        String base = "/api/v1/workflows/runs/manual";
        var preview = lifecycleResponse(schemas, paths.path(base + "/preview").path("get"));
        assertThat(preview.propertyNames()).contains("flowCode", "version", "confirmationDigest", "fields", "effects")
                .doesNotContain("canRetire", "releaseId");
        assertThat(preview.path("appId").path("type").asString()).isEqualTo("string");
        var skill = lifecycleResponse(schemas,
                paths.path("/api/v1/agent-skills/{definitionId}/releases/{releaseId}/retirement-impact").path("get"));
        assertThat(skill.propertyNames()).contains("definitionId", "releaseId", "canRetire", "canAbandon", "references")
                .doesNotContain("confirmationDigest", "flowCode");
        var start = paths.path(base).path("post");
        var body = start.path("requestBody").path("content").path("application/json").path("schema");
        assertThat(flowDocSchema(schemas, body).path("properties").propertyNames())
                .containsExactlyInAnyOrder("requestId", "flowCode", "version", "confirmationDigest", "input");
        var receipt = lifecycleResponse(schemas, start);
        assertThat(receipt.propertyNames()).containsExactlyInAnyOrder("requestId", "runId", "flowCode", "version", "startedAt");
        assertThat(receipt.path("runId").path("type").asString()).isEqualTo("string");
        assertThat(lifecycleResponse(schemas, paths.path(base + "/receipts/{requestId}").path("get"))).isEqualTo(receipt);
    }

    @Test
    void exposesSwaggerUiWithoutBearerToken() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
    }
}
