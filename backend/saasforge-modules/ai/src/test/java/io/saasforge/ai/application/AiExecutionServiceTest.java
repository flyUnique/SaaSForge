package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static io.saasforge.ai.application.AiLifecycleClaimAnswers.snapshotClaim;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiExecutionServiceTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-07-11T00:00:00Z"), ZoneOffset.UTC);

    @Mock
    private AiUseCaseRepository useCases;
    @Mock
    private AiPromptTemplateRepository templates;
    @Mock
    private AiInvocationLifecycleService lifecycleService;
    @Mock
    private AiInvocationLifecycleService asyncLifecycleService;
    @Mock
    private AiModelProfileCapabilityResolver modelProfileResolver;
    @Mock
    private AiModelProvider provider;
    @Mock
    private AiOutputValidator outputValidator;
    @Mock
    private AsyncJobService asyncJobService;

    private AiExecutionService service;

    @BeforeEach
    void setUp() {
        service = new AiExecutionService(
                useCases,
                templates,
                lifecycleService,
                modelProfileResolver,
                outputValidator,
                objectMapper,
                clock,
                properties(),
                null
        );
    }

    @Test
    void executesSyncUseCaseWithLockedTemplateAndStoresRetainedResultPayload() throws Exception {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(syncUseCase()));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));
        stubResolvedProfile();
        when(lifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.Claimed(9001L, 1, clock.instant().plusSeconds(90))));
        when(provider.generate(any())).thenReturn(modelResponse("{\"summary\":\"ok\"}"));

        AiExecutionResult result = service.execute(command(
                contextWith("ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        ));

        ArgumentCaptor<AiInvocationLifecycleCommands.Complete> completeCaptor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.Complete.class);
        verify(lifecycleService).complete(completeCaptor.capture());
        assertThat(result.asyncJobId()).isNull();
        assertThat(result.output().path("summary").asText()).isEqualTo("ok");
        assertThat(completeCaptor.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(completeCaptor.getValue().tenantId()).isEqualTo(1L);
        assertThat(completeCaptor.getValue().invocationId()).isEqualTo(9001L);
    }

    @Test
    void repeatedRequestsKeepTheSameAuthoritativeFingerprint() {
        AiUseCase configuredUseCase = new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L,
                1L,
                "document-summary",
                AiExecutionMode.SYNC,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                true,
                1L,
                1L,
                clock.instant(),
                clock.instant(),
                0L);
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(configuredUseCase));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));
        stubResolvedProfile();
        when(lifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.InProgress(9001L, 1, clock.instant().plusSeconds(90))));
        ExecuteAiUseCaseCommand command = command(contextWith("ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe")));

        assertThatThrownBy(() -> service.execute(command)).isInstanceOf(IllegalStateException.class)
                .hasMessage("AI_INVOCATION_IN_PROGRESS: 9001");
        assertThatThrownBy(() -> service.execute(command)).isInstanceOf(IllegalStateException.class)
                .hasMessage("AI_INVOCATION_IN_PROGRESS: 9001");

        ArgumentCaptor<AiInvocationLifecycleCommands.CreateOrClaim> captor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.CreateOrClaim.class);
        verify(lifecycleService, times(2)).claimRequest(captor.capture());
        assertThat(captor.getAllValues().get(0).requestPayload().has("retainResult")).isFalse();
        assertThat(captor.getAllValues().get(1).requestPayload()).isEqualTo(captor.getAllValues().get(0).requestPayload());
        verify(provider, never()).generate(any());
    }

    @ParameterizedTest
    @EnumSource(AiExecutionMode.class)
    void selectedModelIsCapturedForSyncAndAsyncCalls(AiExecutionMode mode) throws Exception {
        AiUseCase source = syncUseCase();
        AiUseCase configured = new AiUseCase(source.id(), source.appId(), source.tenantId(), source.useCaseCode(),
                mode, source.allowRawInput(), source.requiredSensitivePermission(), "alternate", source.activeTemplateVersion(),
                source.enabled(), source.createdBy(), source.updatedBy(), source.createdAt(), source.updatedAt(), source.versionNo());
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(configured));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));
        when(provider.providerCode()).thenReturn("openai-compatible");
        var selected = new AiResolvedModelProfile(new AiModelProfile("alternate", "openai-compatible", "model-selected", 8000, 50),
                provider, Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(modelProfileResolver.resolve(1L, "alternate")).thenReturn(selected);
        when(lifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.Claimed(9001L, 1, clock.instant().plusSeconds(90))));
        if (mode == AiExecutionMode.SYNC) {
            when(provider.generate(any())).thenReturn(modelResponse("{\"summary\":\"ok\"}"));
        } else {
            when(asyncJobService.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                    .thenAnswer(call -> AsyncJob.create(call.getArgument(0), 7001L, call.getArgument(1), "model-selection", clock.instant()));
        }
        var execution = new AiExecutionService(useCases, templates, lifecycleService, modelProfileResolver, outputValidator,
                objectMapper, clock, properties(), asyncJobService);
        execution.execute(command(contextWith("ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))));
        var claim = ArgumentCaptor.forClass(AiInvocationLifecycleCommands.CreateOrClaim.class);
        verify(lifecycleService).claimRequest(claim.capture());
        assertThat(claim.getValue().modelName()).isEqualTo("model-selected");
        assertThat(claim.getValue().requestPayload().path("modelProfileCode").asText()).isEqualTo("alternate");
        assertThat(claim.getValue().requestPayload().path("maxOutputTokens").asInt()).isEqualTo(50);
        if (mode == AiExecutionMode.SYNC) {
            var request = ArgumentCaptor.forClass(AiModelRequest.class);
            verify(provider).generate(request.capture());
            assertThat(request.getValue().modelName()).isEqualTo("model-selected");
            assertThat(request.getValue().modelProfileCode()).isEqualTo("alternate");
        } else {
            verify(provider, never()).generate(any());
        }
    }

    @Test
    void syncStructuredUseCaseSendsTemplateOutputSchemaToModelProvider() throws Exception {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(syncUseCase()));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));
        stubResolvedProfile();
        when(lifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.Claimed(9001L, 1, clock.instant().plusSeconds(90))));
        when(provider.generate(any())).thenReturn(modelResponse("{\"summary\":\"ok\"}"));

        service.execute(command(
                contextWith("ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        ));

        ArgumentCaptor<AiModelRequest> requestCaptor = ArgumentCaptor.forClass(AiModelRequest.class);
        verify(provider).generate(requestCaptor.capture());
        JsonNode responseSchema = requestCaptor.getValue().responseSchema();
        assertThat(responseSchema).isNotNull();
        assertThat(responseSchema.path("required").get(0).asText()).isEqualTo("summary");
    }

    @Test
    void rejectsRestrictedInputWithoutTheSensitiveInvocationPermission() {
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(syncUseCase()));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));

        assertThatThrownBy(() -> service.execute(command(
                contextWith(), Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        )))
                .isInstanceOf(AiAccessDeniedException.class)
                .extracting(error -> ((AiAccessDeniedException) error).errorCode())
                .isEqualTo("AI_SENSITIVE_INPUT_FORBIDDEN");
        verify(provider, never()).generate(any());
    }

    @Test
    void returnsExistingInvocationForSameTenantUseCaseAndIdempotencyKey() {
        AiInvocation existing = existingInvocation();
        when(useCases.findEffectiveEnabled(1L, 1L, "document-summary")).thenReturn(Optional.of(syncUseCase()));
        when(templates.findEffectiveActive(1L, 1L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate()));
        stubResolvedProfile();
        when(lifecycleService.claimRequest(any())).thenAnswer(snapshotClaim(new AiInvocationClaimResult.Replay(existing)));
        when(lifecycleService.revealResponse(existing)).thenReturn(objectMapper.createObjectNode());

        AiExecutionResult result = service.execute(command(
                contextWith("ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        ));

        assertThat(result.idempotent()).isTrue();
        verify(provider, never()).generate(any());
    }

    @Test
    void asyncExecutionSubmitsOnlyInvocationIdWithTrustedAppScope() {
        AiExecutionService asyncService = new AiExecutionService(
                useCases,
                templates,
                asyncLifecycleService,
                modelProfileResolver,
                outputValidator,
                objectMapper,
                clock,
                properties(),
                asyncJobService
        );
        when(useCases.findEffectiveEnabled(2L, 202L, "document-summary")).thenReturn(Optional.of(asyncUseCase(202L)));
        when(templates.findEffectiveActive(2L, 202L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate(2L, 202L)));
        stubResolvedProfile();
        when(asyncLifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.Claimed(9001L, 1, clock.instant().plusSeconds(90))));
        when(asyncJobService.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                .thenAnswer(invocation -> {
                    SubmitAsyncJobCommand command = invocation.getArgument(0);
                    AsyncJobRequester requester = invocation.getArgument(1);
                    return AsyncJob.create(command, 7001L, requester, "trace-app2-ai", clock.instant());
                });

        AiExecutionResult result = asyncService.execute(command(
                contextWithApp(2L, 202L, "ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        ));

        ArgumentCaptor<AiInvocationLifecycleCommands.CreateOrClaim> claimCaptor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.CreateOrClaim.class);
        ArgumentCaptor<SubmitAsyncJobCommand> submitCaptor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        ArgumentCaptor<AsyncJobRequester> requesterCaptor = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(asyncLifecycleService).claimRequest(claimCaptor.capture());
        verify(asyncJobService).submit(submitCaptor.capture(), requesterCaptor.capture());
        assertThat(claimCaptor.getValue().requestPayload().path("variables").path("document").asText()).isEqualTo("safe");
        SubmitAsyncJobCommand submitted = submitCaptor.getValue();
        assertThat(submitted.sourceAppId()).isEqualTo(2L);
        assertThat(submitted.tenantId()).isEqualTo(202L);
        assertThat(submitted.payload()).containsOnlyKeys("invocationId");
        assertThat(submitted.payload()).doesNotContainKeys("systemPrompt", "userPrompt", "templateSnapshot", "variables");
        assertThat(requesterCaptor.getValue().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(requesterCaptor.getValue().actorId()).isEqualTo(100L);
        assertThat(result.asyncJobId()).isEqualTo(7001L);
    }

    @Test
    void asyncExecutionReturnsTerminalFailureInvocationInsteadOfThrowing() {
        AiExecutionService asyncService = new AiExecutionService(
                useCases,
                templates,
                asyncLifecycleService,
                modelProfileResolver,
                outputValidator,
                objectMapper,
                clock,
                properties(),
                asyncJobService
        );
        when(useCases.findEffectiveEnabled(2L, 202L, "document-summary")).thenReturn(Optional.of(asyncUseCase(202L)));
        when(templates.findEffectiveActive(2L, 202L, "document-summary", 3)).thenReturn(Optional.of(activeTemplate(2L, 202L)));
        stubResolvedProfile();
        when(asyncLifecycleService.claimRequest(any()))
                .thenAnswer(snapshotClaim(new AiInvocationClaimResult.TerminalFailure(9001L, "AI_PROVIDER_PROTOCOL_ERROR")));

        AiExecutionResult result = asyncService.execute(command(
                contextWithApp(2L, 202L, "ai:use-case:invoke-sensitive"),
                Map.of("document", objectMapper.getNodeFactory().textNode("safe"))
        ));

        assertThat(result.invocationId()).isEqualTo(9001L);
        assertThat(result.asyncJobId()).isNull();
        assertThat(result.output()).isNull();
        assertThat(result.idempotent()).isTrue();
        verify(asyncJobService, never()).submit(any(), any());
    }

    @Test
    void executionServiceUsesTrustedAppScopeForMetadataInvocationAndAsyncJobBoundaries() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/application/AiExecutionService.java"
        ));

        assertThat(source).contains("context().appId()");
        assertThat(source).contains("AiModelProfileCapabilityResolver");
        assertThat(source).contains("modelProfileResolver.resolve");
        assertThat(source).contains("findEffectiveEnabled");
        assertThat(source).contains("findEffectiveActive");
        assertThat(source).contains("AiInvocationType.STRUCTURED_USE_CASE");
        assertThat(source).contains("new SubmitAsyncJobCommand(");
        assertThat(source).doesNotContain("findEnabled(tenantId");
        assertThat(source).doesNotContain("findByIdempotencyKey(tenantId");
        assertThat(source).doesNotContain("templateSnapshotPayload");
        assertThat(source).doesNotContain("inputPayload = writeJson");
    }

    private ExecuteAiUseCaseCommand command(SecurityContext context, Map<String, JsonNode> variables) {
        return new ExecuteAiUseCaseCommand(context, "document-summary", variables, "kyc", "100", "idem-1");
    }

    private AiUseCase syncUseCase() {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 1L,
                1L,
                "document-summary",
                AiExecutionMode.SYNC,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                true,
                1L,
                1L,
                clock.instant(),
                clock.instant(),
                0L);
    }

    private AiUseCase asyncUseCase(Long tenantId) {
        return new AiUseCase(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), 2L,
                tenantId,
                "document-summary",
                AiExecutionMode.ASYNC,
                true,
                "ai:use-case:invoke-sensitive",
                "structured-default",
                3,
                true,
                1L,
                1L,
                clock.instant(),
                clock.instant(),
                0L);
    }

    private AiPromptTemplate activeTemplate() {
        return activeTemplate(1L, 1L);
    }

    private AiPromptTemplate activeTemplate(Long appId, Long tenantId) {
        return new AiPromptTemplate(io.saasforge.common.id.MybatisPlusIdGenerator.nextId(),
                appId, tenantId, "document-summary", 3, "system {{document}}", "user {{document}}",
                """
                        {"type":"object","properties":{"document":{"type":"string","classification":"RESTRICTED"}}}
                        """,
                "{\"type\":\"object\",\"properties\":{\"summary\":{\"type\":\"string\"}},\"required\":[\"summary\"]}",
                new java.math.BigDecimal("0.1"), 200, AiPromptTemplate.Status.ACTIVE,
                1L,
                1L,
                clock.instant(), clock.instant(), 0L
        );
    }

    private AiInvocation existingInvocation() {
        return new AiInvocation(9001L, 1L, 1L, null, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3, "openai-compatible", "gpt-test", "idem-1", AiInvocationStatus.SUCCEEDED, 1, null, null, clock.instant(), storedPayload("request"), null, storedPayload("response"), null, "{}", null, null, (clock.instant()).plusSeconds(2592000), clock.instant(), clock.instant(), clock.instant(), 0L, true);
    }

    private AiModelResponse modelResponse(String output) throws Exception {
        return new AiModelResponse("req-1", objectMapper.readTree(output), 12, 4);
    }

    private AiProperties properties() {
        AiProperties properties = new AiProperties();
        AiProperties.ModelProfile profile = new AiProperties.ModelProfile();
        profile.setModel("gpt-test");
        profile.setMaxInputTokens(16_000);
        profile.setMaxOutputTokens(2_000);
        properties.setModelProfiles(Map.of("structured-default", profile));
        return properties;
    }

    private AiModelProfile modelProfile() {
        return new AiModelProfile("structured-default", "openai-compatible", "gpt-test", 16_000, 2_000);
    }

    private void stubResolvedProfile() {
        Set<AiProviderCapability> capabilities = Set.of(AiProviderCapability.STRUCTURED_OUTPUT);
        when(provider.providerCode()).thenReturn("openai-compatible");
        AiResolvedModelProfile resolvedProfile = new AiResolvedModelProfile(modelProfile(), provider, capabilities);
        when(modelProfileResolver.resolve(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq("structured-default")))
                .thenReturn(resolvedProfile);
    }

    private static AiStoredPayload storedPayload(String seed) {
        return new AiStoredPayload(seed + "-payload", new AiPayloadDigest("a".repeat(64))
        );
    }

    private static SecurityContext contextWith(String... permissions) {
        return contextWithApp(1L, 1L, permissions);
    }

    private static SecurityContext contextWithApp(Long appId, Long tenantId, String... permissions) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "TCSP", "Tenant " + tenantId, 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "AI operator", "INTERNAL"),
                Set.of("OPS"),
                Set.of(permissions),
                List.of(),
                "trace-ai-execution"
        );
    }
}
