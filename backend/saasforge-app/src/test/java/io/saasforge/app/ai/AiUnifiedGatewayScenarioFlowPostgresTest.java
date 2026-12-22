package io.saasforge.app.ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsServer;
import com.sun.net.httpserver.HttpsConfigurator;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.metadata.MetadataOwner;
import java.time.Duration;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.ai.application.ExecuteAiUseCaseCommand;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real configuration APIs, IAM, PostgreSQL, async worker and a controlled unified HTTP gateway. */
@SpringBootTest(classes = {io.saasforge.app.SaaSForgeApplication.class, AiUnifiedGatewayScenarioFlowPostgresTest.TransportConfiguration.class},
        properties = {
        "saasforge.ai.enabled=true", "saasforge.ai.provider=company-gateway",
        "saasforge.ai.request-timeout=5s", "saasforge.ocr.enabled=true", "saasforge.ocr.provider=custom-http", "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
        "saasforge.ai.model-profiles.structured-default.model=", "saasforge.ai.model-profiles.multimodal-default.model=",
        "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"
})
@AutoConfigureMockMvc
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiUnifiedGatewayScenarioFlowPostgresTest {
    private static final JsonMapper JSON = JsonContractSupport.strictMapper();
    private static final String CLIENT = "platform-admin-web";
    private static final String ORIGIN = "http://127.0.0.1:15173";
    private static final String PASSWORD = "Test-only-" + UUID.randomUUID();
    private static final String GATEWAY_KEY = "synthetic-gateway-" + UUID.randomUUID();
    private static final String CATALOG_KEY = "synthetic-catalog-" + UUID.randomUUID();
    private static final String CATALOG_BASE_PATH = "/catalog-fixture/v1";
    private static final AtomicReference<String> CATALOG_RESPONSE = new AtomicReference<>();
    private static final List<String> MODELS = new CopyOnWriteArrayList<>();
    private static final java.util.concurrent.CountDownLatch FIRST_DELTA = new java.util.concurrent.CountDownLatch(1);
    private static final AtomicReference<JsonNode> OCR_REQUEST = new AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicInteger OCR_CALLS = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger AI_CALLS = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicBoolean RETRY_OCR_HTTP = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicReference<String> PLANNER_OUTPUT = new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicBoolean RETRY_HTTP = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean STREAM_LENGTH = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean SPLIT_ECHO = new java.util.concurrent.atomic.AtomicBoolean();
    private static final AtomicReference<Runnable> BEFORE_FINAL = new AtomicReference<>(() -> { });
    private static final AtomicReference<UnaryOperator<ProviderHttpCredentials.Request>> REPLACE_REQUEST =
            new AtomicReference<>(UnaryOperator.identity());
    private static final AtomicReference<Throwable> GATEWAY_FAILURE = new AtomicReference<>();
    private static final String OCR_HEADER = "Literal Fixture " + UUID.randomUUID();
    private static final ControlledHttpsIdentity TLS = ControlledHttpsIdentity.create(List.of("ai-ocr-provider.test"));
    private static final HttpsServer GATEWAY = gateway();

    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired private MockMvc mvc;
    @Autowired private AiExecutionService executions;
    @Autowired private io.saasforge.ai.application.GovernedModelTurnService turns;
    @Autowired private io.saasforge.ai.port.AiModelProvider provider;
    @Autowired private io.saasforge.ocr.application.OcrApplicationService ocr;
    @Autowired private AsyncJobWorker worker;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private IamAuthenticationService authentication;
    @Autowired private AppClientResolver clients;
    @Autowired private CredentialManagementService credentialRecords;
    @Autowired private CredentialBindingRepository credentialBindings;
    @Autowired private CredentialUnitOfWork credentialTransactions;
    @Autowired private HttpProviderRegistrations providerRegistrations;
    @Autowired private AiProperties aiProperties;
    @Autowired private AiModelDeploymentRevisionPort deploymentRevision;
    @Autowired private AiModelProfileRegistry modelProfiles;
    @Autowired private ModelProfileBindingResolver modelBindings;
    @Autowired private io.saasforge.ai.port.AiModelProfileCatalogRepository modelCatalog;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.ai.openai-compatible.base-url", () -> address() + "/v1");
        registry.add("saasforge.ai.openai-compatible.provider-id", () -> HttpProviderAdoptionFixture.AI_ID);
        registry.add("saasforge.ocr.custom-http.auth-mode", () -> "AUTHENTICATED");
        registry.add("saasforge.ocr.custom-http.base-url", () -> address() + "/ocr/recognize?api-version=2026-11-09");
        registry.add("saasforge.ocr.custom-http.provider-id", () -> HttpProviderAdoptionFixture.OCR_ID);
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
        registry.add("saasforge.bootstrap.admin.enabled", () -> true);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> PASSWORD);
        registry.add("saasforge.bootstrap.admin.execution-id", () -> "ai-model-catalog-controlled-flow");
    }

    @AfterAll static void closeGateway() { GATEWAY.stop(0); TLS.close(); }

    @TestConfiguration(proxyBeanMethods = false)
    static class TransportConfiguration {
        @Bean("asyncJobTrigger")
        AsyncJobTrigger controlledJobTrigger() {
            return new AsyncJobTrigger() {
                @Override public boolean supports(AsyncJobTriggerMode mode) {
                    return mode == AsyncJobTriggerMode.THREAD || mode == AsyncJobTriggerMode.SCHEDULED;
                }

                @Override public void trigger(AsyncJob job) {
                    // This fixture drives the real worker explicitly before applying each transport fault.
                    requireSupported(job.triggerMode());
                }
            };
        }

        @Bean FlywayMigrationStrategy importProviderCredentials() {
            return flyway -> HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                    "AI_ENABLED", "true", "AI_PROVIDER", "company-gateway",
                    "AI_OPENAI_COMPATIBLE_BASE_URL", address() + "/v1", "AI_OPENAI_COMPATIBLE_API_KEY", GATEWAY_KEY,
                    "OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED", "OCR_CUSTOM_HTTP_BASE_URL", address() + "/ocr/recognize?api-version=2026-11-09",
                    "HTTP_PROVIDER_LEGACY_OCR_PUBLIC_QUERY", "true", "OCR_CUSTOM_HTTP_AUTHORIZATION", OCR_HEADER));
        }

        @Bean @org.springframework.context.annotation.Primary
        ProviderHttpCredentials interceptedCredentialUse(
                @org.springframework.beans.factory.annotation.Qualifier("managedHttpProviderCredentials") ProviderHttpCredentials managed) {
            return new ProviderHttpCredentials() {
                @Override public java.net.http.HttpClient httpClient() { return managed.httpClient(); }
                @Override public Route requireRoute(Long id, long revision, Protocol protocol, String code, java.net.URI endpoint) {
                    return managed.requireRoute(id, revision, protocol, code, endpoint);
                }
                @Override public String deploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
                    return managed.deploymentRevision(selection, predecessor, sourceAppId, tenantId);
                }
                @Override public String agentDeploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
                    return managed.agentDeploymentRevision(selection, predecessor, sourceAppId, tenantId);
                }
                @Override public <T> T use(Request request, Function<Lease, T> action) {
                    var actual = REPLACE_REQUEST.getAndSet(UnaryOperator.identity()).apply(request);
                    return managed.use(actual, lease -> {
                        BEFORE_FINAL.getAndSet(() -> { }).run();
                        return action.apply(lease);
                    });
                }
            };
        }

        @Bean("managedProviderHttpClient") java.net.http.HttpClient controlledProviderClient() {
            return java.net.http.HttpClient.newBuilder().sslContext(TLS.sslContext())
                    .followRedirects(java.net.http.HttpClient.Redirect.NEVER).build();
        }
    }

    private static String address() { return "https://127.0.0.1:" + GATEWAY.getAddress().getPort(); }

    @Test
    void modelMenuHasAnExplicitAppAggregatePermission() {
        assertThat(jdbc.queryForMap("SELECT metadata_scope,app_id,permission_type,resource_code,action_code FROM sys_permission WHERE permission_code='ai:model:*'"))
                .containsEntry("metadata_scope", "APP")
                .containsEntry("app_id", 1L)
                .containsEntry("permission_type", "MENU")
                .containsEntry("resource_code", "ai:model")
                .containsEntry("action_code", "*");
    }

    @Test
    void syncsSharedModelsThroughAnIndependentlyAuthorizedGatewayRoute() throws Exception {
        jdbc.update("UPDATE sys_app_client SET allowed_origins=CAST(? AS jsonb) WHERE client_code=?",
                JSON.writeValueAsString(List.of(ORIGIN)), CLIENT);
        var login = request("POST", "/api/v1/auth/login", null,
                Map.of("clientCode", CLIENT, "account", "admin", "password", PASSWORD), 200);
        String token = login.path("accessToken").asText();
        var client = clients.resolve(CLIENT, Set.of(RefreshClientType.ADMIN_WEB), ORIGIN);
        var context = authentication.createSecurityContext(1L, 1L, client.appContext())
                .withSessionId(Long.parseLong(login.path("sessionId").asText()));
        String sync = "/api/v1/ai/models/gateway/sync";
        request("POST", sync, token, Map.of("appId", "2", "endpoint", "https://fixture.invalid"), 400);
        request("POST", sync, token, null, 422);
        var registration = request("POST", "/api/v1/credential-http-providers", token, Map.of("ownerScope", "GLOBAL",
                "protocol", "OPENAI_COMPATIBLE_MODELS", "providerCode", "company-gateway",
                "endpoint", address() + CATALOG_BASE_PATH + "/models",
                "scheme", "API_KEY"), 200);
        var secret = credentialRecords.create(context, new CreateCredentialCommand(
                io.saasforge.credential.core.model.CredentialScope.global(), "fixture-ai-model-catalog",
                "Model list fixture", new CredentialMaterial.ApiKey(CATALOG_KEY), null));
        request("PUT", "/api/v1/credential-http-providers/binding", token, Map.of("ownerScope", "GLOBAL",
                "providerId", registration.path("id").asText(), "revision", "1", "credentialId", secret.id().toString()), 200);
        var endpoint = aiProperties.getOpenaiCompatible();
        String originalBaseUrl = endpoint.getBaseUrl();
        Long originalModelsProviderId = endpoint.getModelsProviderId();
        try {
            endpoint.setBaseUrl(address() + CATALOG_BASE_PATH);
            endpoint.setModelsProviderId(registration.path("id").asLong());
            CATALOG_RESPONSE.set("""
                    {"object":"list","data":[{"id":"sync-model-a"},{"id":"org/sync-model-b"},{"id":"sync-model-a"}]}
                    """);
            try (var threads = Executors.newFixedThreadPool(2)) {
                var first = threads.submit(() -> request("POST", sync, token, null, 200));
                var second = threads.submit(() -> request("POST", sync, token, null, 200));
                var results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
                assertThat(results).extracting(result -> result.path("imported").asInt()).containsExactlyInAnyOrder(2, 0);
                assertThat(results).extracting(result -> result.path("skipped").asInt()).containsExactlyInAnyOrder(0, 2);
            }
            assertThat(request("GET", "/api/v1/ai/models/gateway?pageSize=1", token, null, 200).path("total").asText())
                    .isEqualTo("2");
            assertThat(request("GET", "/api/v1/ai/model-profiles?pageSize=100", token, null, 200).path("items"))
                    .anySatisfy(item -> assertThat(item.path("modelName").asText()).isEqualTo("org/sync-model-b"));
            long otherApp = 42901L;
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), otherApp, 1L);
            assertThat(modelProfiles.resolve(context.appId(), "sync-model-a"))
                    .isEqualTo(modelProfiles.resolve(otherApp, "sync-model-a"));
            assertThat(modelProfiles.resolve(otherApp, "sync-model-a").maxInputTokens()).isEqualTo(16000);
            assertThat(jdbc.queryForObject("select to_regclass('ai_gateway_model')::text", String.class)).isNull();
            assertThat(jdbc.queryForList("""
                    select p.metadata_scope, p.app_id, p.created_by, r.metadata_scope as revision_scope,
                           r.app_id as revision_app_id, r.action, r.actor_id
                    from ai_model_profile p join ai_model_profile_revision r on r.model_id=p.id
                    where p.metadata_scope='GLOBAL'
                    """))
                    .hasSize(2).allSatisfy(row -> assertThat(row)
                            .containsEntry("metadata_scope", "GLOBAL").containsEntry("app_id", null)
                            .containsEntry("revision_scope", "GLOBAL").containsEntry("revision_app_id", null)
                            .containsEntry("created_by", 1L).containsEntry("actor_id", 1L).containsEntry("action", "CREATE"));
            assertThat(jdbc.queryForObject("""
                    select count(*) from http_provider_dispatch where operation='AI_LIST_MODELS'
                        and source_app_id=1 and tenant_id=1 and job_id is null and returned_at is not null
                    """, Integer.class)).isEqualTo(2);

            CATALOG_RESPONSE.set(JSON.writeValueAsString(Map.of("data", List.of(
                    Map.of("id", "must-not-import"), Map.of("id", CATALOG_KEY)))));
            request("POST", sync, token, null, 422);
            assertThat(jdbc.queryForObject("select count(*) from ai_model_profile where metadata_scope='GLOBAL'", Integer.class))
                    .isEqualTo(2);
        } finally {
            endpoint.setModelsProviderId(originalModelsProviderId);
            endpoint.setBaseUrl(originalBaseUrl);
        }
    }

    @Test
    void managesTwoSceneModelsThroughOneGatewayAndPreservesQueuedModelSnapshot() throws Exception {
        jdbc.update("UPDATE sys_app_client SET allowed_origins=CAST(? AS jsonb) WHERE client_code=?",
                JSON.writeValueAsString(List.of(ORIGIN)), CLIENT);
        JsonNode login = request("POST", "/api/v1/auth/login", null,
                Map.of("clientCode", CLIENT, "account", "admin", "password", PASSWORD), 200);
        String token = login.path("accessToken").asText();
        assertThat(token).isNotBlank();
        var client = clients.resolve(CLIENT, Set.of(RefreshClientType.ADMIN_WEB), ORIGIN);
        SecurityContext context = authentication.createSecurityContext(1L, 1L, client.appContext())
                .withSessionId(Long.parseLong(login.path("sessionId").asText()));

        assertThat(request("GET", "/api/v1/ai/model-profiles", token, null, 200).path("items").isEmpty()).isTrue();
        request("POST", "/api/v1/ai/models", token, model("text-a", "gateway-a"), 200);
        request("POST", "/api/v1/ai/models", token, model("text-b", "gateway-b"), 200);
        var directory = request("GET", "/api/v1/ai/model-profiles?pageNo=1&pageSize=1", token, null, 200);
        assertThat(directory.path("total").asText()).isEqualTo("2");
        assertThat(directory.path("hasNext").asBoolean()).isTrue();
        assertThat(directory.path("items").get(0).path("code").asText()).isEqualTo("text-a");
        createScene(token, "scene-a", "text-a", "SYNC");
        createScene(token, "scene-b", "text-b", "SYNC");
        createScene(token, "queued-scene", "text-a", "ASYNC");

        var first = executions.execute(command(context, "scene-a", "a-1"));
        var second = executions.execute(command(context, "scene-b", "b-1"));
        assertThat(first.output().path("model").asText()).isEqualTo("gateway-a");
        assertThat(second.output().path("model").asText()).isEqualTo("gateway-b");
        assertThat(MODELS).containsExactly("gateway-a", "gateway-b");

        var queued = executions.execute(command(context, "queued-scene", "queued-1"));
        assertThat(queued.asyncJobId()).isNotNull();
        assertThat(MODELS).hasSize(2);
        var update = new LinkedHashMap<>(model("text-a", "gateway-a-next"));
        update.remove("code"); update.put("expectedVersionNo", "0");
        var changed = request("PUT", "/api/v1/ai/models/text-a", token, update, 200);
        assertThat(changed.path("versionNo").asText()).isEqualTo("1");
        var resubmitted = executions.execute(command(context, "queued-scene", "queued-1"));
        assertThat(resubmitted.idempotent()).isTrue();
        assertThat(resubmitted.invocationId()).isEqualTo(queued.invocationId());
        var replayed = executions.execute(command(context, "scene-a", "a-1"));
        assertThat(replayed.idempotent()).isTrue();
        assertThat(replayed.invocationId()).isEqualTo(first.invocationId());
        assertThat(replayed.output().path("model").asText()).isEqualTo("gateway-a");
        assertThat(MODELS).hasSize(2);
        assertThat(worker.runById(queued.asyncJobId())).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM async_job WHERE job_id=?", String.class, queued.asyncJobId())).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT model_name FROM ai_invocation WHERE id=?", String.class, queued.invocationId())).isEqualTo("gateway-a");
        assertThat(MODELS).containsExactly("gateway-a", "gateway-b", "gateway-a");
        assertThat(executions.execute(command(context, "scene-a", "a-2")).output().path("model").asText()).isEqualTo("gateway-a-next");

        request("POST", "/api/v1/ai/use-cases/scene-a/tenant-override", token, null, 200);
        request("PUT", "/api/v1/ai/use-cases/scene-a/model-profile", token,
                Map.of("modelProfileCode", "text-b", "expectedUseCaseVersionNo", "0"), 200);
        assertThat(executions.execute(command(context, "scene-a", "a-3")).output().path("model").asText()).isEqualTo("gateway-b");
        assertThat(jdbc.queryForObject("SELECT model_profile_code FROM ai_use_case WHERE app_id=1 AND tenant_id IS NULL AND use_case_code='scene-a'",
                String.class)).isEqualTo("text-a");
        request("POST", "/api/v1/ai/models/text-b/disable", token, Map.of("expectedVersionNo", "0"), 200);
        assertThatThrownBy(() -> executions.execute(command(context, "scene-b", "b-disabled"))).isInstanceOf(RuntimeException.class);
        assertThat(MODELS).containsExactly("gateway-a", "gateway-b", "gateway-a", "gateway-a-next", "gateway-b");

        var history = request("GET", "/api/v1/ai/models/text-a/revisions", token, null, 200);
        assertThat(history.path("total").asText()).isEqualTo("2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_model_profile WHERE app_id=1 AND created_by=1 AND updated_by=1", Long.class)).isEqualTo(2);
        var registered = request("GET", "/api/v1/credential-http-providers?ownerScope=GLOBAL", token, null, 200);
        assertThat(registered).extracting(provider -> provider.path("protocol").asText())
                .filteredOn(protocol -> !"OPENAI_COMPATIBLE_MODELS".equals(protocol))
                .containsExactlyInAnyOrder("OPENAI_COMPATIBLE", "CUSTOM_OCR");
        assertThat(registered.toString()).doesNotContain(GATEWAY_KEY, OCR_HEADER, CATALOG_KEY);
        var substitute = verifyProviderManagement(token, registered);
        verifyPublicationMapping(context);
        createScene(token, "managed-refusal", "text-a", "SYNC");
        verifyManagedSse(context);
        verifySplitCredentialEcho(context);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> verifyCompleteStreamFailure(context),
                () -> verifyNoReplayAfterResponseBeforeOwnerCommit(context),
                () -> verifyKnownRetry(context),
                () -> verifyGovernedOutputRetry(context, "AI_PLANNER_OUTPUT_INVALID", "{\"outcome\":\"FINAL\"}"),
                () -> verifyGovernedOutputRetry(context, "AI_FINAL_OUTPUT_SCHEMA_INVALID", "{\"outcome\":\"FINAL\",\"assistant\":42}"),
                () -> verifyAgentPublicationMapping(context),
                () -> verifyManagedOcr(context),
                () -> verifyDenials(context, substitute),
                () -> verifyStalePublication(context));
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        assertThat(jdbc.queryForList("""
                select source_app_id,execution_tenant_id,owner_scope,admission_phase from credential_use_log
                where consumer_type='HTTP_PROVIDER' and admission_phase='DISPATCH_ADMITTED'
                """)).hasSizeGreaterThanOrEqualTo(7).allSatisfy(row -> assertThat(row)
                        .containsEntry("source_app_id", 1L).containsEntry("execution_tenant_id", 1L)
                        .containsEntry("owner_scope", "GLOBAL"));
        assertThat(GATEWAY_FAILURE.get()).isNull();
    }

    private ProviderHttpCredentials.Route verifyProviderManagement(String token, JsonNode registered) throws Exception {
        String path = "/api/v1/credential-http-providers";
        String credentialId = "";
        for (JsonNode provider : registered) {
            if ("CUSTOM_OCR".equals(provider.path("protocol").asText())) credentialId = provider.path("credentialId").asText();
        }
        assertThat(credentialId).isNotBlank();
        JsonNode created = request("POST", path, token, Map.of("ownerScope", "GLOBAL",
                "protocol", "OPENAI_COMPATIBLE", "providerCode", "company-gateway",
                "endpoint", address() + "/registered-original", "scheme", "API_KEY"), 200);
        String id = created.path("id").asText();
        var binding = request("PUT", path + "/binding", token, Map.of("ownerScope", "GLOBAL",
                "providerId", id, "revision", "1", "credentialId", credentialId), 200);
        String oldBinding = binding.path("bindingId").asText();
        assertThat(oldBinding).isNotBlank();
        JsonNode revised = request("PUT", path, token, Map.of("ownerScope", "GLOBAL", "providerId", id,
                "expectedRevision", "1", "endpoint", address() + "/registered-updated", "scheme", "API_KEY"), 200);
        assertThat(revised.path("revision").asText()).isEqualTo("2");
        assertThat(revised.hasNonNull("credentialId")).isFalse();
        var rebound = request("PUT", path + "/binding", token, Map.of("ownerScope", "GLOBAL",
                "providerId", id, "revision", "2", "credentialId", credentialId), 200);
        assertThat(rebound.path("bindingId").asText()).isNotEqualTo(oldBinding);
        assertThat(jdbc.queryForObject("select status from credential_binding where id=?", String.class,
                Long.valueOf(oldBinding))).isEqualTo("UNBOUND");
        assertThat(request("GET", path + "?ownerScope=TENANT", token, null, 200)).isEmpty();
        var tenantRoute = request("POST", path, token, Map.of("ownerScope", "TENANT",
                "protocol", "OPENAI_COMPATIBLE", "providerCode", "tenant-ui-fixture",
                "endpoint", address() + "/tenant-provider", "scheme", "API_KEY"), 200);
        assertThat(request("GET", path + "?ownerScope=TENANT", token, null, 200)).hasSize(1);
        assertThat(jdbc.queryForMap("""
                select app_id,tenant_id,created_by_type,created_by_id from http_provider_registration where id=?
                """, Long.valueOf(tenantRoute.path("id").asText())))
                .containsEntry("app_id", 1L).containsEntry("tenant_id", 1L)
                .containsEntry("created_by_type", "SYS_USER").containsEntry("created_by_id", 1L);
        return new ProviderHttpCredentials.Route(Long.valueOf(id), 2, MetadataOwner.global(),
                ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE, "company-gateway",
                java.net.URI.create(address() + "/registered-updated"));
    }

    private ReleaseAccess releaseAccess(SecurityContext context) {
        return new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(context.actor().actorType(), context.actor().actorId(), null), context);
    }

    private void verifyPublicationMapping(SecurityContext context) throws Exception {
        var endpoint = aiProperties.getOpenaiCompatible();
        String predecessor = io.saasforge.common.crypto.Sha256Digests.framed(aiProperties.getProvider(),
                aiProperties.getProtocol(), endpoint.getBaseUrl(), aiProperties.getRequestTimeout().toString(),
                Integer.toString(aiProperties.getMaxAttempts()));
        assertThat(deploymentRevision.revision(context.appId(), context.tenantId(), "text-a")).isEqualTo(predecessor);
        assertThat(deploymentRevision.agentRevision(context.appId(), context.tenantId(), "text-a")).isEqualTo(predecessor);
        var access = releaseAccess(context);
        String accepted = modelBindings.currentRevision(access, "text-a");
        var selected = aiProperties.openAiSelection(false);
        var alternate = new ProviderHttpCredentials.Route(49040203L, 1, MetadataOwner.tenant(context.appId(), context.tenantId()),
                selected.protocol(), selected.code(), selected.endpoint());
        providerRegistrations.insert(new HttpProviderRegistrations.Registration(alternate, CredentialAuthenticationScheme.BEARER),
                context.actor().actorId(), null);
        try {
            endpoint.setProviderId(alternate.id());
            assertThat(modelBindings.currentRevision(access, "text-a")).isNotEqualTo(accepted);
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, context.tenantId());
            assertThatThrownBy(() -> deploymentRevision.revision(2L, context.tenantId(), "text-a"))
                    .hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
        } finally {
            endpoint.setProviderId(selected.id());
        }
        assertThat(modelBindings.currentRevision(access, "text-a")).isEqualTo(accepted);
    }

    private void verifyStalePublication(SecurityContext context) {
        assertThatThrownBy(() -> modelBindings.currentRevision(releaseAccess(context), "text-a"))
                .hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
    }

    private void verifyManagedSse(SecurityContext context) {
        var schema = JSON.createObjectNode().put("type", "string");
        var command = new io.saasforge.ai.application.ExecuteGovernedModelTurnCommand(context, "text-a",
                List.of(io.saasforge.ai.port.AiMessage.userText("Return a streaming answer")), schema, List.of(),
                io.saasforge.ai.port.AiToolChoiceMode.NONE, 0, 512, "CONTROLLED_SCENE", "stream", "stream-1");
        var text = new StringBuilder();
        var result = turns.execute(command, new io.saasforge.ai.application.AiGovernedStream() {
            @Override public void claimed(Long id, int attempt) { }
            @Override public void text(Long id, int attempt, long sequence, String value) {
                text.append(value);
                FIRST_DELTA.countDown();
            }
            @Override public boolean cancelled() { return false; }
            @Override public void finished(Long id, int attempt, boolean validated) { }
        });
        assertThat(result.safeErrorCode()).isNull();
        assertThat(result.finalOutput().asText()).isEqualTo("first delta plus last");
        assertThat(text).hasToString("first delta plus last");
    }

    private void verifySplitCredentialEcho(SecurityContext context) {
        SPLIT_ECHO.set(true);
        var schema = JSON.createObjectNode().put("type", "string");
        var command = new io.saasforge.ai.application.ExecuteGovernedModelTurnCommand(context, "text-a",
                List.of(io.saasforge.ai.port.AiMessage.userText("Check an unsafe reply")), schema, List.of(),
                io.saasforge.ai.port.AiToolChoiceMode.NONE, 0, 512, "CONTROLLED_SCENE", "stream", "split-echo");
        var text = new StringBuilder();
        var result = turns.execute(command, new io.saasforge.ai.application.AiGovernedStream() {
            @Override public void claimed(Long id, int attempt) { }
            @Override public void text(Long id, int attempt, long sequence, String value) { text.append(value); }
            @Override public boolean cancelled() { return false; }
            @Override public void finished(Long id, int attempt, boolean validated) { }
        });
        assertThat(result.safeErrorCode()).isEqualTo("AI_PROVIDER_RESPONSE_UNSAFE");
        assertThat(text).hasToString("ordinary text ");
        assertThat(jdbc.queryForObject("select returned_at is null from http_provider_dispatch where owner_id=?",
                Boolean.class, result.invocationId())).isTrue();
    }

    private void verifyCompleteStreamFailure(SecurityContext context) {
        STREAM_LENGTH.set(true);
        var command = new io.saasforge.ai.application.ExecuteGovernedModelTurnCommand(context, "text-a",
                List.of(io.saasforge.ai.port.AiMessage.userText("Check a truncated reply")),
                JSON.createObjectNode().put("type", "string"), List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE,
                0, 512, "CONTROLLED_SCENE", "stream", "truncated-stream");
        var result = turns.execute(command, new io.saasforge.ai.application.AiGovernedStream() {
            @Override public void claimed(Long id, int attempt) { }
            @Override public void text(Long id, int attempt, long sequence, String value) { }
            @Override public boolean cancelled() { return false; }
            @Override public void finished(Long id, int attempt, boolean validated) { }
        });
        assertThat(result.safeErrorCode()).isEqualTo("AI_STREAM_STOP_REJECTED");
        assertThat(jdbc.queryForObject("select returned_at is not null from http_provider_dispatch where owner_id=?",
                Boolean.class, result.invocationId())).isTrue();
    }

    private void verifyNoReplayAfterResponseBeforeOwnerCommit(SecurityContext context) {
        var accepted = executions.execute(command(context, "queued-scene", "response-before-owner"));
        assertThat(worker.runById(accepted.asyncJobId())).isTrue();
        assertThat(jdbc.queryForObject("select returned_at is not null from http_provider_dispatch where owner_id=?",
                Boolean.class, accepted.invocationId())).isTrue();
        // Recreate the durable crash point after receipt and before the owning invocation wrote its result.
        jdbc.update("""
                update ai_invocation set status='RUNNING',lease_expires_at=clock_timestamp()-interval '1 second',
                    completed_at=null,response_payload=null,response_digest=null,provider_request_id=null
                where id=?
                """, accepted.invocationId());
        jdbc.update("""
                update ai_invocation_attempt set status='RUNNING',finished_at=null,duration_millis=null
                where invocation_id=?
                """, accepted.invocationId());
        jdbc.update("update async_job set status='PENDING',next_run_at=clock_timestamp(),finished_at=null where job_id=?",
                accepted.asyncJobId());
        int before = AI_CALLS.get();
        assertThat(worker.runById(accepted.asyncJobId())).isTrue();
        assertThat(AI_CALLS).hasValue(before);
        assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch where owner_id=?",
                Integer.class, accepted.invocationId())).isEqualTo(1);
    }

    private void verifyKnownRetry(SecurityContext context) {
        RETRY_HTTP.set(true);
        var accepted = executions.execute(command(context, "queued-scene", "retry-http-503"));
        int before = AI_CALLS.get();
        assertThat(worker.runById(accepted.asyncJobId())).isTrue();
        assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, accepted.asyncJobId()))
                .isEqualTo("WAITING_RETRY");
        assertThat(jdbc.queryForObject("select safe_error_code from ai_invocation_attempt where invocation_id=?", String.class,
                accepted.invocationId())).isEqualTo("AI_PROVIDER_HTTP_503");
        jdbc.update("update async_job set next_run_at=clock_timestamp() where job_id=?", accepted.asyncJobId());
        assertThat(worker.runById(accepted.asyncJobId())).isTrue();
        assertThat(AI_CALLS).hasValue(before + 2);
        assertThat(jdbc.queryForObject("select status from async_job where job_id=?", String.class, accepted.asyncJobId()))
                .isEqualTo("SUCCEEDED");
    }

    private void verifyGovernedOutputRetry(SecurityContext context, String code, String invalid) {
        var command = new io.saasforge.ai.application.ExecuteGovernedModelTurnCommand(context, "text-a",
                List.of(io.saasforge.ai.port.AiMessage.userText("Validate a governed output")),
                JSON.createObjectNode().put("type", "string"), List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE,
                0, 512, "CONTROLLED_SCENE", "governed", code);
        PLANNER_OUTPUT.set(invalid);
        int before = AI_CALLS.get();
        var failed = turns.execute(command);
        assertThat(failed.safeErrorCode()).isEqualTo(code);
        assertThat(failed.retryable()).isTrue();
        assertThat(jdbc.queryForObject("""
                select a.status='RETRYABLE_FAILED' and d.returned_at is not null
                from ai_invocation_attempt a join http_provider_dispatch d on d.owner_id=a.invocation_id
                    and d.tenant_id=a.tenant_id and d.source_app_id=a.source_app_id and d.attempt_no=a.attempt_no
                where a.invocation_id=? and a.safe_error_code=?
                """, Boolean.class, failed.invocationId(), code)).isTrue();
        jdbc.update("update ai_invocation set next_attempt_at=clock_timestamp() where id=?", failed.invocationId());
        PLANNER_OUTPUT.set("{\"outcome\":\"FINAL\",\"assistant\":\"validated retry\"}");
        try {
            var accepted = turns.execute(command);
            assertThat(accepted.invocationId()).isEqualTo(failed.invocationId());
            assertThat(accepted.safeErrorCode()).isNull();
            assertThat(accepted.finalOutput().asText()).isEqualTo("validated retry");
            assertThat(AI_CALLS).hasValue(before + 2);
        } finally {
            PLANNER_OUTPUT.set(null);
        }
    }

    private void verifyAgentPublicationMapping(SecurityContext context) {
        var endpoint = aiProperties.getOpenaiCompatible();
        String base = endpoint.getBaseUrl();
        Long id = endpoint.getProviderId();
        Long agentId = endpoint.getAgentProviderId();
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,
                context.appId(), null);
        var owners = org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        org.mockito.Mockito.when(owners.requireAllowed(context, owner, "agent:definition:manage"))
                .thenReturn(new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
        var adapter = new io.saasforge.app.metadatarelease.adapter.AgentReleaseTargetResourceAdapter(modelBindings, owners);
        var content = agentPublicationContent();
        var access = releaseAccess(context);
        try {
            endpoint.setBaseUrl(address() + "/team%2Fa/v1");
            var ordinaryTarget = aiProperties.openAiSelection(false);
            var ordinary = new ProviderHttpCredentials.Route(49040204L, 1, MetadataOwner.global(),
                    ordinaryTarget.protocol(), ordinaryTarget.code(), ordinaryTarget.endpoint());
            providerRegistrations.insert(new HttpProviderRegistrations.Registration(ordinary, CredentialAuthenticationScheme.BEARER),
                    context.actor().actorId(), null);
            endpoint.setProviderId(ordinary.id());
            endpoint.setAgentProviderId(49040205L);
            var agentTarget = aiProperties.openAiSelection(true);
            assertThat(agentTarget.endpoint()).isNotEqualTo(ordinary.endpoint());
            var agent = new ProviderHttpCredentials.Route(agentTarget.id(), 1, MetadataOwner.app(context.appId()),
                    agentTarget.protocol(), agentTarget.code(), agentTarget.endpoint());
            var registration = new HttpProviderRegistrations.Registration(agent, CredentialAuthenticationScheme.API_KEY);
            var credential = credentialRecords.create(context, new CreateCredentialCommand(registration.scope(), "agent-sdk-fixture",
                    "Agent SDK fixture", new CredentialMaterial.ApiKey("sdk-fixture-" + UUID.randomUUID()), null));
            var policy = registration.policy();
            var binding = new CredentialBinding(49040206L, registration.scope(), credential.id(), registration.consumer(),
                    HttpProviderRegistrations.PURPOSE, policy.target(), registration.scheme(), credential.policyGeneration(), 1,
                    null, Set.of(), null, CredentialBinding.Status.ACTIVE, 0, MetadataMaintenanceActor.from(context),
                    java.time.Instant.now(), null, null, registration.scope(), policy, null);
            credentialTransactions.required(() -> {
                providerRegistrations.insert(registration, context.actor().actorId(), null);
                credentialBindings.insert(binding);
                providerRegistrations.attach(registration, binding);
                return null;
            });
            String ordinaryRevision = modelBindings.currentRevision(access, "text-a");
            var prepared = adapter.inspect(context, owner, content);
            assertThat(credentialTransactions.required(() -> adapter.lock(context, owner, content))).isEqualTo(prepared);
            verifyAgentPublicationForeignApp(context, owners, adapter, content);

            endpoint.setAgentProviderId(null);
            assertThatThrownBy(() -> adapter.inspect(context, owner, content)).hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
            assertThatThrownBy(() -> credentialTransactions.required(() -> adapter.lock(context, owner, content)))
                    .hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
            assertThat(modelBindings.currentRevision(access, "text-a")).isEqualTo(ordinaryRevision);
            endpoint.setAgentProviderId(agent.id());
            assertThat(credentialTransactions.required(() -> adapter.lock(context, owner, content))).isEqualTo(prepared);
            jdbc.update("update credential set status='REVOKED' where id=?", credential.id());
            assertThatThrownBy(() -> credentialTransactions.required(() -> adapter.lock(context, owner, content)))
                    .hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
            assertThat(modelBindings.currentRevision(access, "text-a")).isEqualTo(ordinaryRevision);
        } finally {
            endpoint.setBaseUrl(base);
            endpoint.setProviderId(id);
            endpoint.setAgentProviderId(agentId);
        }
    }

    private void verifyAgentPublicationForeignApp(SecurityContext source,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort owners,
            io.saasforge.agent.port.metadata.AgentReleaseResourcePort adapter,
            io.saasforge.agent.core.definition.AgentReleaseContent content) {
        var foreign = new SecurityContext(source.tenantContext(), new io.saasforge.security.AppContext(2L, "app-2", "App 2", 1L),
                source.actor(), source.roleCodes(), source.permissionCodes(), source.dataScopes(), source.traceId())
                .withSessionId(source.sessionId());
        var nativeOwner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,
                foreign.appId(), null);
        org.mockito.Mockito.when(owners.requireAllowed(foreign, nativeOwner, "agent:definition:manage"))
                .thenReturn(new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(nativeOwner, null, false));
        var original = modelCatalog.find(source.appId(), "text-a").orElseThrow();
        var now = java.time.Instant.now();
        var profile = new io.saasforge.ai.core.AiManagedModelProfile(49040207L, foreign.appId(), original.code(),
                original.settings(), true, 0L, source.actor().actorId(), source.actor().actorId(), now, now,
                io.saasforge.metadata.MetadataScope.APP, null);
        credentialTransactions.required(() -> {
            modelCatalog.insert(profile, new io.saasforge.ai.core.AiModelProfileRevision(49040208L, profile,
                    io.saasforge.ai.core.AiModelProfileRevision.Action.CREATE, source.actor().actorId(), now));
            return null;
        });
        assertThat(modelBindings.currentRevision(releaseAccess(foreign), "text-a")).matches("[0-9a-f]{64}");
        assertThatThrownBy(() -> adapter.inspect(foreign, nativeOwner, content)).hasMessage("AI_MODEL_DEPLOYMENT_UNAVAILABLE");
    }

    private static io.saasforge.agent.core.definition.AgentReleaseContent agentPublicationContent() {
        return new io.saasforge.agent.core.definition.AgentReleaseContent(
                io.saasforge.agent.core.definition.AgentExecutionMode.AGENT_LOOP, "text-a", Set.of("MULTI_MESSAGE"), "Controlled instruction",
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL, io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL,
                JSON.createObjectNode().put("type", "object"),
                new io.saasforge.agent.core.policy.AgentRetentionPolicy(Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7), Duration.ofDays(7)),
                new io.saasforge.agent.core.policy.AgentTimingPolicy(Duration.ofMinutes(5)), Set.of("agent-runtime"),
                Set.of(io.saasforge.security.PrincipalType.SYS_USER), Set.of(io.saasforge.security.AuthenticationMethod.BEARER),
                4, 8, 1, 300_000L, 16_000L, 2_000L, 65_536L,
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY,
                io.saasforge.agent.core.approval.AgentApprovalMode.NONE);
    }

    private void verifyManagedOcr(SecurityContext context) {
        var input = new io.saasforge.ocr.application.OcrUrlInput(java.net.URI.create("https://files.example.test/file.png"),
                "original.png", "image/png", 640, 480);
        var command = io.saasforge.ocr.application.SubmitOcrRecognitionCommand.fromUrl(context, input,
                io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, "controlled-ocr", "custom-http");
        var accepted = ocr.submit(command);
        assertThat(worker.runById(accepted.jobId())).isTrue();
        assertThat(jdbc.queryForObject("select provider_request_id from ocr_recognition where id=?", String.class,
                accepted.recognitionId())).isEqualTo("controlled-ocr-result");
        assertThat(OCR_REQUEST.get()).isEqualTo(JSON.valueToTree(Map.of("recognitionType", "GENERAL_TEXT",
                "file", Map.of("url", input.url().toString(), "contentType", "image/png", "filename", "original.png"))));
        assertThat(OCR_CALLS).hasValue(1);

        jdbc.update("""
                update ocr_recognition set completed_at=null,result_payload=null,result_summary_payload='{}'::jsonb,provider_request_id=null
                where id=?
                """, accepted.recognitionId());
        jdbc.update("update async_job set status='PENDING',next_run_at=clock_timestamp(),finished_at=null where job_id=?", accepted.jobId());
        assertThat(worker.runById(accepted.jobId())).isTrue();
        assertThat(OCR_CALLS).hasValue(1);
        assertThat(jdbc.queryForObject("select count(*) from http_provider_dispatch where owner_id=?",
                Integer.class, accepted.recognitionId())).isEqualTo(1);

        RETRY_OCR_HTTP.set(true);
        var retry = ocr.submit(io.saasforge.ocr.application.SubmitOcrRecognitionCommand.fromUrl(context, input,
                io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, "controlled-ocr-retry", "custom-http"));
        assertThat(worker.runById(retry.jobId())).isTrue();
        assertThat(jdbc.queryForObject("select last_error from async_job where job_id=?", String.class, retry.jobId()))
                .isEqualTo("CUSTOM_HTTP_503");
        jdbc.update("update async_job set next_run_at=clock_timestamp() where job_id=?", retry.jobId());
        assertThat(worker.runById(retry.jobId())).isTrue();
        assertThat(OCR_CALLS).hasValue(3);
        assertThat(jdbc.queryForObject("select provider_request_id from ocr_recognition where id=?", String.class, retry.recognitionId()))
                .isEqualTo("controlled-ocr-result");
    }

    private void verifyDenials(SecurityContext context, ProviderHttpCredentials.Route substitute) throws Exception {
        int before = AI_CALLS.get();
        var forged = new io.saasforge.ai.port.AiModelRequest("text-a", "gateway-a-next",
                List.of(io.saasforge.ai.port.AiMessage.userText("Forged request")), 0, 512, java.time.Duration.ofSeconds(3),
                null, List.of(), io.saasforge.ai.port.AiToolChoiceMode.NONE,
                new io.saasforge.ai.port.AiModelInvocationContext(context.appId(), context.tenantId(), "forged"));
        assertThatThrownBy(() -> provider.generate(forged)).isInstanceOfSatisfying(
                io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));
        REPLACE_REQUEST.set(request -> new ProviderHttpCredentials.Request(request.route(), request.attempt(),
                request.operation(), request.profile(), "substituted-model", request.timeout()));
        assertThatThrownBy(() -> executions.execute(command(context, "managed-refusal", "wrong-model")))
                .isInstanceOfSatisfying(io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));

        REPLACE_REQUEST.set(request -> new ProviderHttpCredentials.Request(substitute, request.attempt(),
                request.operation(), request.profile(), request.target(), request.timeout()));
        assertThatThrownBy(() -> executions.execute(command(context, "managed-refusal", "same-owner-other-target")))
                .isInstanceOfSatisfying(io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));
        assertThat(AI_CALLS).hasValue(before);
        var foreignRoute = registerForeignCredential(context);
        REPLACE_REQUEST.set(request -> new ProviderHttpCredentials.Request(foreignRoute, request.attempt(),
                request.operation(), request.profile(), request.target(), request.timeout()));
        assertThatThrownBy(() -> executions.execute(command(context, "managed-refusal", "wrong-owner")))
                .isInstanceOfSatisfying(io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));

        Long key = jdbc.queryForObject("""
                select b.credential_id from http_provider_credential_binding s join credential_binding b on b.id=s.binding_id
                where s.provider_id=?
                """, Long.class, Long.valueOf(HttpProviderAdoptionFixture.AI_ID));
        BEFORE_FINAL.set(() -> jdbc.update("update credential set status='REVOKED' where id=?", key));
        assertThatThrownBy(() -> executions.execute(command(context, "managed-refusal", "revoked-credential")))
                .isInstanceOfSatisfying(io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));
        jdbc.update("update credential set status='ACTIVE' where id=?", key);
        BEFORE_FINAL.set(() -> jdbc.update("""
                insert into http_provider_registration(id,revision,owner_scope,app_id,tenant_id,protocol,provider_code,endpoint,
                    scheme,created_at,created_by_type,created_by_id,creation_execution_ref)
                select id,2,owner_scope,app_id,tenant_id,protocol,provider_code,endpoint,scheme,clock_timestamp(),'SYS_USER',?,null
                from http_provider_registration where id=? and revision=1
                """, context.actor().actorId(), Long.valueOf(HttpProviderAdoptionFixture.AI_ID)));
        assertThatThrownBy(() -> executions.execute(command(context, "managed-refusal", "stale-revision")))
                .isInstanceOfSatisfying(io.saasforge.ai.adapter.provider.ProviderException.class, error ->
                        assertThat(error.code()).isEqualTo("AI_PROVIDER_CREDENTIAL_DENIED"));
        assertThat(AI_CALLS).hasValue(before);
    }

    private ProviderHttpCredentials.Route registerForeignCredential(SecurityContext current) throws Exception {
        long foreignTenant = 98102L;
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), current.appId(), foreignTenant);
        String source = "fixture:foreign-provider-import";
        var owner = MetadataOwner.tenant(current.appId(), foreignTenant);
        var route = new ProviderHttpCredentials.Route(49040201L, 1, owner,
                ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE, "company-gateway", java.net.URI.create(address() + "/v1/chat/completions"));
        var registration = new HttpProviderRegistrations.Registration(route, CredentialAuthenticationScheme.API_KEY);
        var scope = registration.scope();
        var context = SecurityContext.systemExecution(
                new io.saasforge.security.TenantContext(foreignTenant, "tenant-" + foreignTenant, "ORGANIZATION", "Fixture tenant", 0L),
                current.appContext(), source, source);
        var credential = credentialRecords.importCurrent(context, new CreateCredentialCommand(scope, "foreign-provider-key",
                "Foreign provider fixture", new CredentialMaterial.ApiKey("controlled-foreign-" + java.util.UUID.randomUUID()), null), 1);
        var policy = registration.policy();
        var binding = new CredentialBinding(49040202L, scope, credential.id(), registration.consumer(), HttpProviderRegistrations.PURPOSE,
                policy.target(), registration.scheme(), credential.policyGeneration(), 1, null, Set.of(), null,
                CredentialBinding.Status.ACTIVE, 0, MetadataMaintenanceActor.system(source), java.time.Instant.now(),
                null, null, scope, policy, null);
        credentialTransactions.required(() -> {
            providerRegistrations.insert(registration, null, source);
            credentialBindings.insert(binding);
            providerRegistrations.attach(registration, binding);
            return null;
        });
        return route;
    }

    private void createScene(String token, String code, String model, String mode) throws Exception {
        var body = new LinkedHashMap<String, Object>();
        body.put("ownerScope", "APP"); body.put("useCaseCode", code); body.put("executionMode", mode);
        body.put("allowRawInput", false); body.put("modelProfileCode", model);
        body.put("systemPromptTemplate", "Return a JSON object with the model name.");
        body.put("userPromptTemplate", "Identify the selected model.");
        body.put("variableSchemaJson", "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");
        body.put("outputJsonSchema", "{\"type\":\"object\",\"properties\":{\"model\":{\"type\":\"string\"}},\"required\":[\"model\"],\"additionalProperties\":false}");
        body.put("temperature", "0.1"); body.put("maxOutputTokens", 512);
        request("POST", "/api/v1/ai/use-cases", token, body, 200);
        request("POST", "/api/v1/ai/use-cases/" + code + "/shared-templates/1/activate", token,
                Map.of("expectedUseCaseVersionNo", "0", "expectedTemplateVersionNo", "0"), 200);
    }

    private static Map<String, Object> model(String code, String name) {
        return Map.of("code", code, "modelName", name, "maxInputTokens", 16000, "maxOutputTokens", 2000,
                "inputModalities", List.of("TEXT"), "imageInputTokenReserve", 4096, "audioInputTokenReserve", 8192, "enabled", true);
    }

    private static ExecuteAiUseCaseCommand command(SecurityContext context, String code, String key) {
        return new ExecuteAiUseCaseCommand(context, code, Map.of(), "CONTROLLED_SCENE", code, key);
    }

    private JsonNode request(String method, String path, String token, Object body, int expected) throws Exception {
        var builder = MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path).header("Origin", ORIGIN);
        if (token != null) builder.header("Authorization", "Bearer " + token);
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsBytes(body));
        var response = mvc.perform(builder).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s %s: %s", method, path, response.getContentAsString()).isEqualTo(expected);
        return JSON.readTree(response.getContentAsString()).path("data");
    }

    private static HttpsServer gateway() {
        try {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(TLS.sslContext()));
            server.createContext("/v1/chat/completions", AiUnifiedGatewayScenarioFlowPostgresTest::reply);
            server.createContext(CATALOG_BASE_PATH + "/models", AiUnifiedGatewayScenarioFlowPostgresTest::replyCatalog);
            server.createContext("/ocr/recognize", AiUnifiedGatewayScenarioFlowPostgresTest::replyOcr);
            server.start(); return server;
        } catch (IOException error) { throw new ExceptionInInitializerError(error); }
    }

    private static void replyCatalog(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("GET")
                    || !("Bearer " + CATALOG_KEY).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    || !(CATALOG_BASE_PATH + "/models").equals(exchange.getRequestURI().toString())) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            byte[] body = CATALOG_RESPONSE.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static void reply(HttpExchange exchange) throws IOException {
        try {
            AI_CALLS.incrementAndGet();
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer " + GATEWAY_KEY);
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            if (request.path("stream").asBoolean()) {
                stream(exchange, request);
                return;
            }
            String model = request.path("model").asText();
            if (RETRY_HTTP.getAndSet(false)) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            MODELS.add(model);
            String planner = PLANNER_OUTPUT.getAndSet(null);
            byte[] body = JSON.writeValueAsBytes(Map.of("id", "controlled-" + MODELS.size(), "model", model,
                    "choices", List.of(Map.of("message", Map.of("content", planner == null ? JSON.writeValueAsString(Map.of("model", model)) : planner))),
                    "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        } catch (Throwable failure) {
            GATEWAY_FAILURE.set(failure);
            byte[] error = "Controlled gateway fixture failed".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, error.length);
            try (var output = exchange.getResponseBody()) { output.write(error); }
        }
    }
    private static void stream(HttpExchange exchange, JsonNode request) throws Exception {
        assertThat(request.path("stream_options").path("include_usage").asBoolean()).isTrue();
        assertThat(exchange.getRequestHeaders().getFirst("Accept")).isEqualTo("text/event-stream");
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (var output = exchange.getResponseBody()) {
            if (STREAM_LENGTH.getAndSet(false)) {
                frame(output, Map.of("id", "length-request", "choices", List.of(Map.of("index", 0,
                        "delta", Map.of(), "finish_reason", "length"))));
                frame(output, Map.of("id", "length-request", "choices", List.of(),
                        "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
                output.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (SPLIT_ECHO.getAndSet(false)) {
                int middle = GATEWAY_KEY.length() / 2;
                frame(output, Map.of("id", "split-echo", "choices", List.of(Map.of("index", 0, "delta",
                        Map.of("content", "{\"outcome\":\"FINAL\",\"assistant\":\"ordinary text " + GATEWAY_KEY.substring(0, middle))))));
                frame(output, Map.of("id", "split-echo", "choices", List.of(Map.of("index", 0, "delta",
                        Map.of("content", GATEWAY_KEY.substring(middle) + "\"}"), "finish_reason", "stop"))));
                return;
            }
            frame(output, Map.of("id", "stream-request", "choices", List.of(Map.of("index", 0,
                    "delta", Map.of("content", "{\"outcome\":\"FINAL\",\"assistant\":\"first delta")))));
            assertThat(FIRST_DELTA.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            frame(output, Map.of("id", "stream-request", "choices", List.of(Map.of("index", 0,
                    "delta", Map.of("content", " plus last\"}"), "finish_reason", "stop"))));
            frame(output, Map.of("id", "stream-request", "choices", List.of(),
                    "usage", Map.of("prompt_tokens", 10, "completion_tokens", 5)));
            output.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void frame(java.io.OutputStream output, Map<String, Object> value) throws IOException {
        output.write(("data: " + JSON.writeValueAsString(value) + "\n\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }

    private static void replyOcr(HttpExchange exchange) throws IOException {
        OCR_CALLS.incrementAndGet();
        try {
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo(OCR_HEADER);
            assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("api-version=2026-11-09");
            OCR_REQUEST.set(JSON.readTree(exchange.getRequestBody().readAllBytes()));
            if (RETRY_OCR_HTTP.getAndSet(false)) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] body = JSON.writeValueAsBytes(Map.of("providerRequestId", "controlled-ocr-result",
                    "documentType", "GENERAL_TEXT", "fields", List.of(), "textBlocks", List.of(), "tables", List.of(),
                    "warnings", List.of("fixture-warning")));
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        } catch (RuntimeException | AssertionError failure) {
            GATEWAY_FAILURE.set(failure);
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        }
    }

}
