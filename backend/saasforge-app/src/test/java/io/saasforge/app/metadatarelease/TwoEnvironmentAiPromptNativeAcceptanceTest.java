package io.saasforge.app.metadatarelease;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.StringNode;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.ExecuteAiUseCaseCommand;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real source author HTTP, two independent native stores/HTTP receivers, and prompt resolution without inference. */
@Testcontainers
class TwoEnvironmentAiPromptNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final String CODE = "ordinary_native_prompt";
    private static final BigDecimal TEMPERATURE = new BigDecimal("0.123456789012345678");
    private static final String VARIABLES = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"required\":[\"name\"],\"additionalProperties\":false}";
    private static final String OUTPUT = "{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"required\":[\"answer\"]}";

    @Test
    void firstOrdinaryAppAndTenantPromptsTransferBindResolveAndRestoreIndependentlyAcrossTwoApps() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                var sourceShared = ordinaryPublished(fixture.source, sourceApp, 1L, "APP", "App " + appIndex);
                var sourceTenant = ordinaryPublished(fixture.source, sourceApp, fixture.source.tenantA, "TENANT", "Tenant " + appIndex);
                assertResolved(fixture.source, sourceApp, fixture.source.tenantA, "Tenant " + appIndex, "source-tenant-" + appIndex, "planner-safe");
                assertResolved(fixture.source, sourceApp, fixture.source.tenantB, "App " + appIndex, "source-app-" + appIndex, "planner-safe");

                AiPromptTemplate preservedDraft = null;
                if (appIndex == 0) {
                    ordinaryPublished(fixture.target, targetApp, 1L, "APP", "Previous App");
                    ordinaryNextSharedPublished(fixture.target, targetApp, "Previous App");
                    ordinaryCreate(fixture.target, targetApp, fixture.target.tenantA, "TENANT", "Unpublished tenant input");
                    preservedDraft = fixture.target.bean(AiPromptTemplateRepository.class)
                            .findByScope(targetApp, fixture.target.tenantA, CODE, 1).orElseThrow();
                    assertResolved(fixture.target, targetApp, fixture.target.tenantB, "Previous App", "target-before", "planner-safe");
                }
                String operation = "ai-native-ordinary:" + appIndex;
                var sourceAccess = fixture.source.access(sourceApp, fixture.source.tenantA);
                var promoted = fixture.promote(List.of(
                        new ExportRequest(new ArtifactKey("AI_PROMPT", "APP", sourceAccess.appCode(), null, CODE), sourceShared.id(), "ai"),
                        new ExportRequest(new ArtifactKey("AI_PROMPT", "TENANT", sourceAccess.appCode(), "tenant-a", CODE), sourceTenant.id(), "ai")),
                        operation, sourceApp, targetApp);
                var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(sourceAccess, promoted.sourceBundleId());
                assertThat(bundle.artifacts()).hasSize(2).allSatisfy(artifact -> {
                    assertThat(artifact.ref().key().resourceType()).isEqualTo("AI_PROMPT");
                    assertThat(artifact.ref().key().appCode()).isEqualTo(sourceAccess.appCode());
                    var portable = parse(fixture.source, artifact.payloadJson());
                    assertThat(portable.path("configurationBoundary").asText()).isEqualTo("CURRENT_USE_CASE_AT_EXPORT");
                    assertThat(parse(fixture.source, portable.path("prompt").path("variableSchemaJson").asText())).isEqualTo(parse(fixture.source, VARIABLES));
                    assertThat(artifact.payloadJson()).doesNotContain("\"appId\"", "\"tenantId\"", "\"createdBy\"", "\"updatedBy\"", "\"apiKey\"");
                });
                Long installation = fixture.bindAll(promoted, sourceApp, targetApp);
                installation = bindTargetModels(fixture.target, installation, targetApp, bundle.artifacts());
                var bound = fixture.target.bean(EnvironmentBindingService.class).bindings(fixture.target.access(targetApp, 1L), installation);
                assertThat(bound).anySatisfy(binding -> {
                    assertThat(binding.value()).isInstanceOf(BindingValue.CodeReference.class);
                    var model = (BindingValue.CodeReference) binding.value();
                    assertThat(model.kind()).isEqualTo(BindingValue.Kind.MODEL_PROFILE);
                    assertThat(model.owner().scope()).isEqualTo(io.saasforge.metadata.MetadataScope.GLOBAL);
                    assertThat(model.owner().appId()).isNull();
                    assertThat(model.code()).isEqualTo("planner-safe");
                }).anySatisfy(binding -> assertThat(binding.value()).isEqualTo(new BindingValue.Tenant(fixture.target.tenantA)));
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                assertThat(applied.items()).hasSize(2).allSatisfy(item -> {
                    assertThat(item.nativeVersion().key().owner().appId()).isEqualTo(targetApp);
                    assertThat(item.nativeVersion().versionId()).isPositive().isNotEqualTo(sourceShared.id()).isNotEqualTo(sourceTenant.id());
                });
                assertResolved(fixture.target, targetApp, fixture.target.tenantA, "Tenant " + appIndex, "target-tenant-" + appIndex, "multimodal-default");
                assertResolved(fixture.target, targetApp, fixture.target.tenantB, "App " + appIndex, "target-app-" + appIndex, "planner-safe");
                assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, null, CODE)).hasValueSatisfying(
                        config -> assertThat(config.modelProfileCode()).isEqualTo("planner-safe"));
                assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, fixture.target.tenantA, CODE)).hasValueSatisfying(
                        config -> assertThat(config.modelProfileCode()).isEqualTo("multimodal-default"));
                assertThat(fixture.target.bean(AiPromptTemplateRepository.class)
                        .findEffectiveActive(targetApp, fixture.target.tenantA, CODE,
                                fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, fixture.target.tenantA, CODE).orElseThrow().activeTemplateVersion()))
                        .hasValueSatisfying(prompt -> {
                            assertThat(prompt.appId()).isEqualTo(targetApp);
                            assertThat(prompt.tenantId()).isEqualTo(fixture.target.tenantA);
                            assertThat(prompt.temperature()).isEqualByComparingTo(TEMPERATURE);
                            assertThat(parse(fixture.target, prompt.outputJsonSchema())).isEqualTo(parse(fixture.target, OUTPUT));
                        });
                if (appIndex == 0) {
                    assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(fixture.target.otherAppId, null, CODE)).isEmpty();
                    assertUnavailable(fixture.target, fixture.target.otherAppId, fixture.target.tenantA, "other-app-before-install");
                } else {
                    // The other App was restored already and must keep its own previous prompt.
                    assertResolved(fixture.target, fixture.target.appId, fixture.target.tenantB, "Previous App", "other-app-during-second", "planner-safe");
                }
                var restored = fixture.target.restore(applied, operation + ":restore", targetApp);
                assertThat(restored.items()).hasSize(2);
                if (appIndex == 0) {
                    assertResolved(fixture.target, targetApp, fixture.target.tenantB, "Previous App", "target-app-restored", "planner-safe");
                    assertUnavailable(fixture.target, targetApp, fixture.target.tenantA, "target-tenant-restored-unpublished");
                    assertThat(fixture.target.bean(AiPromptTemplateRepository.class)
                            .findByScope(targetApp, fixture.target.tenantA, CODE, 1)).contains(preservedDraft);
                    assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, fixture.target.tenantA, CODE))
                            .hasValueSatisfying(config -> assertThat(config.activeTemplateVersion()).isEqualTo(1));
                } else {
                    assertUnavailable(fixture.target, targetApp, fixture.target.tenantA, "target-tenant-withdrawn");
                    assertUnavailable(fixture.target, targetApp, fixture.target.tenantB, "target-app-withdrawn");
                    assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, null, CODE))
                            .hasValueSatisfying(config -> assertThat(config.enabled()).isFalse());
                    assertThat(fixture.target.bean(AiUseCaseRepository.class).findByScope(targetApp, fixture.target.tenantA, CODE))
                            .hasValueSatisfying(config -> assertThat(config.enabled()).isFalse());
                }
                assertResolved(fixture.source, sourceApp, fixture.source.tenantA, "Tenant " + appIndex, "source-after-tenant-" + appIndex, "planner-safe");
                assertResolved(fixture.source, sourceApp, fixture.source.tenantB, "App " + appIndex, "source-after-app-" + appIndex, "planner-safe");
            }
        }
    }

    private static Long bindTargetModels(TwoEnvironmentMetadataReleaseFixture.Environment environment, Long installation, long app,
            List<io.saasforge.metadatarelease.core.model.PortableArtifact> artifacts) {
        var bindings = environment.bean(EnvironmentBindingService.class);
        var access = environment.access(app, 1L);
        for (var artifact : artifacts) {
            var key = io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(artifact.ref(), "ai.model");
            var profile = artifact.ref().key().metadataScope().equals("APP") ? "planner-safe" : "multimodal-default";
            var current = bindings.bindings(access, installation).stream().filter(binding -> binding.logicalKey().equals(key)).findFirst().orElseThrow();
            var candidate = bindings.candidates(access, installation, key,
                new io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery(0, 100, profile))
                .items().stream().filter(item -> item.value() instanceof BindingValue.CodeReference reference
                        && reference.kind() == BindingValue.Kind.MODEL_PROFILE && reference.code().equals(profile))
                .findFirst().orElseThrow();
            bindings.bind(access, installation, key, candidate.value(), current.revision());
        }
        return installation;
    }

    private static JsonNode ordinaryCreate(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant,
            String scope, String label) {
        var payload = authorPayload(label + " first");
        payload.put("ownerScope", scope);
        payload.put("useCaseCode", CODE);
        var created = request(environment, app, tenant, "POST", "/api/v1/ai/use-cases", payload);
        String root = scope.equals("APP") ? "sharedUseCase" : "tenantUseCase";
        String templates = scope.equals("APP") ? "sharedTemplates" : "tenantTemplates";
        assertThat(created.path(root).path("versionNo").asText()).isEqualTo("0");
        assertThat(created.path(templates).get(0).path("status").asText()).isEqualTo("DRAFT");
        return created;
    }
    private static AiPromptTemplate ordinaryPublished(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            long app, long tenant, String scope, String label) {
        var created = ordinaryCreate(environment, app, tenant, scope, label);
        var payload = authorPayload(label);
        String root = scope.equals("APP") ? "sharedUseCase" : "tenantUseCase";
        String templates = scope.equals("APP") ? "sharedTemplates" : "tenantTemplates";
        payload.put("expectedUseCaseVersionNo", created.path(root).path("versionNo").asText());
        payload.put("expectedTemplateVersionNo", created.path(templates).get(0).path("versionNo").asText());
        var saved = request(environment, app, tenant, "PUT", "/api/v1/ai/use-cases/" + CODE + (scope.equals("APP") ? "/shared-draft" : "/draft"), payload);
        var active = request(environment, app, tenant, "POST", "/api/v1/ai/use-cases/" + CODE
                + (scope.equals("APP") ? "/shared-templates/1/activate" : "/templates/1/activate"), Map.of(
                "expectedUseCaseVersionNo", saved.path(root).path("versionNo").asText(),
                "expectedTemplateVersionNo", saved.path(templates).get(0).path("versionNo").asText()));
        assertThat(active.path(templates).get(0).path("status").asText()).isEqualTo("ACTIVE");
        return environment.bean(AiPromptTemplateRepository.class).findByScope(app, scope.equals("APP") ? null : tenant, CODE, 1).orElseThrow();
    }
    private static void ordinaryNextSharedPublished(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, String label) {
        var next = request(environment, app, 1L, "POST", "/api/v1/ai/use-cases/" + CODE + "/shared-draft", Map.of());
        JsonNode draft = null;
        for (var template : next.path("sharedTemplates")) {
            if (template.path("status").asText().equals("DRAFT")) draft = template;
        }
        assertThat(draft).isNotNull();
        int ordinal = draft.path("templateVersion").asInt();
        assertThat(ordinal).isEqualTo(2);
        var payload = authorPayload(label);
        payload.put("expectedUseCaseVersionNo", next.path("sharedUseCase").path("versionNo").asText());
        payload.put("expectedTemplateVersionNo", draft.path("versionNo").asText());
        var saved = request(environment, app, 1L, "PUT", "/api/v1/ai/use-cases/" + CODE + "/shared-draft", payload);
        JsonNode savedDraft = null;
        for (var template : saved.path("sharedTemplates")) {
            if (template.path("status").asText().equals("DRAFT")) savedDraft = template;
        }
        assertThat(savedDraft).isNotNull();
        request(environment, app, 1L, "POST", "/api/v1/ai/use-cases/" + CODE + "/shared-templates/2/activate", Map.of(
                "expectedUseCaseVersionNo", saved.path("sharedUseCase").path("versionNo").asText(),
                "expectedTemplateVersionNo", savedDraft.path("versionNo").asText()));
    }
    private static LinkedHashMap<String, Object> authorPayload(String label) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("executionMode", "ASYNC"); payload.put("allowRawInput", false);
        payload.put("modelProfileCode", "planner-safe"); payload.put("systemPromptTemplate", label + " system {{name}}");
        payload.put("userPromptTemplate", label + " user {{name}}"); payload.put("variableSchemaJson", VARIABLES);
        payload.put("outputJsonSchema", OUTPUT); payload.put("temperature", TEMPERATURE.toPlainString()); payload.put("maxOutputTokens", 777);
        return payload;
    }
    private static void assertResolved(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant, String label, String key, String expectedModel) {
        var caller = environment.caller(app, tenant);
        var result = environment.bean(AiExecutionService.class).execute(new ExecuteAiUseCaseCommand(caller, CODE,
                Map.of("name", StringNode.valueOf("Ada $1 \\")), "native-prompt-acceptance", key, key));
        assertThat(result.asyncJobId()).isPositive(); assertThat(result.output()).isNull();
        var view = environment.bean(AiInvocationQueryService.class).get(caller, result.invocationId(), true);
        var json = parse(environment, view.request());
        assertThat(json.path("systemPrompt").asText()).isEqualTo(label + " system Ada $1 \\");
        assertThat(json.path("userPrompt").asText()).isEqualTo(label + " user Ada $1 \\");
        assertThat(json.path("outputJsonSchema")).isEqualTo(parse(environment, OUTPUT));
        assertThat(json.path("modelProfileCode").asText()).isEqualTo(expectedModel);
        assertThat(json.path("maxOutputTokens").asInt()).isEqualTo(777);
        assertThat(environment.jdbc.queryForObject("select source_app_id from ai_invocation where id=?", Long.class, result.invocationId())).isEqualTo(app);
        assertThat(environment.jdbc.queryForObject("select tenant_id from ai_invocation where id=?", Long.class, result.invocationId())).isEqualTo(tenant);
        assertThat(environment.jdbc.queryForObject("select status from async_job where job_id=?", String.class, result.asyncJobId())).isEqualTo("PENDING");
        assertThatThrownBy(() -> environment.bean(AiInvocationQueryService.class)
                .get(environment.caller(app == environment.appId ? environment.otherAppId : environment.appId, tenant), result.invocationId(), true))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private static void assertUnavailable(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant, String key) {
        assertThatThrownBy(() -> environment.bean(AiExecutionService.class).execute(new ExecuteAiUseCaseCommand(environment.caller(app, tenant),
                CODE, Map.of("name", StringNode.valueOf("Ada")), "native-prompt-acceptance", key, key)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private static JsonNode request(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant,
            String method, String path, Object payload) {
        try {
            var request = HttpRequest.newBuilder(environment.baseUri().resolve(path)).timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + environment.bearer(app, tenant)).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(environment.bean(ObjectMapper.class).writeValueAsString(payload))).build();
            var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).withFailMessage("Ordinary AI author request failed: %s %s -> %s", method, path, response.body()).isEqualTo(200);
            return parse(environment, response.body()).path("data");
        } catch (IOException failure) { throw new AssertionError(failure); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
    }
    private static JsonNode parse(TwoEnvironmentMetadataReleaseFixture.Environment environment, String json) {
        try { return environment.bean(ObjectMapper.class).readTree(json); }
        catch (tools.jackson.core.JacksonException invalid) { throw new AssertionError(invalid); }
    }
}
