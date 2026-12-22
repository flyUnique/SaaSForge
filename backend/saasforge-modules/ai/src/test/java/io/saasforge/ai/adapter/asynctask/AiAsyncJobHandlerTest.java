package io.saasforge.ai.adapter.asynctask;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.application.AiInvocationClaimResult;
import io.saasforge.ai.application.AiInvocationLifecycleCommands;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AiAsyncJobHandlerTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-07-11T00:00:00Z"), ZoneOffset.UTC);

    @Mock
    private AiInvocationRepository invocations;
    @Mock
    private AiInvocationLifecycleService lifecycleService;
    @Mock
    private AiModelProvider provider;
    @Mock
    private AiModelProfileCapabilityResolver profileResolver;
    @Mock
    private AiOutputValidator outputValidator;

    @Test
    void asyncJobRetainsRequestAndResponseUnderGovernedRetentionPolicy() throws Exception {
        AiInvocationPayloadCodec codec = mock(AiInvocationPayloadCodec.class);
        AiInvocationLifecycleService retainedLifecycle = new AiInvocationLifecycleService(
                invocations, codec, new AiInvocationRetentionPolicy(Duration.ofDays(30)), clock, org.mockito.Mockito.mock(io.saasforge.ai.port.AiInvocationDebugRepository.class), null);
        AtomicReference<AiInvocation> current = new AtomicReference<>(invocation());
        when(invocations.findByIdForUpdate(1L, 1L, 9001L)).thenAnswer(ignored -> Optional.of(current.get()));
        when(invocations.findById(1L, 1L, 9001L)).thenAnswer(ignored -> Optional.of(current.get()));
        when(invocations.updateIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            current.set(call.getArgument(0));
            return true;
        });
        AiStoredPayload storedResponse = new AiStoredPayload("response-payload", new AiPayloadDigest("b".repeat(64)));
        when(codec.encode(any(), any())).thenReturn(storedResponse);
        AiAsyncJobHandler handler = new AiAsyncJobHandler(
                invocations, retainedLifecycle, profileResolver, outputValidator, objectMapper, clock
        );
        AsyncJob job = AsyncJob.create(
                1L, 1L, 7001L, AiAsyncJobHandler.JOB_TYPE, "ai_invocation", "9001",
                Map.of("invocationId", "9001"), 3, "idem-1", AsyncJobTriggerMode.SCHEDULED,
                0, null, "trace-ai", clock.instant()
        );
        when(codec.decode(any(), any())).thenReturn(objectMapper.readTree("""
                {
                  "modelProfileCode":"structured-default",
                  "modelName":"gpt-test",
                  "systemPrompt":"system",
                  "userPrompt":"user",
                  "temperature":0.1,
                  "maxOutputTokens":200,
                  "timeoutMillis":5000,
                  "outputJsonSchema":{"type":"object"}
                }
                """));
        stubResolvedProfile();
        when(provider.generate(any())).thenReturn(new AiModelResponse(
                "req-1", objectMapper.readTree("{\"summary\":\"ok\"}"), 12, 4
        ));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsOnlyKeys("invocationId", "provider", "providerRequestId", "outputFieldCount");
        assertThat(current.get().status()).isEqualTo(AiInvocationStatus.SUCCEEDED);
        assertThat(current.get().requestPayload()).isEqualTo(invocation().requestPayload());
        assertThat(current.get().responsePayload()).isEqualTo(storedResponse);
        assertThat(current.get().requestRedactedAt()).isNull();
        assertThat(current.get().responseRedactedAt()).isNull();
        assertThat(current.get().retentionExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofDays(30)));
    }

    @Test
    void asyncJobSendsRetainedOutputSchemaToModelProvider() throws Exception {
        AiAsyncJobHandler handler = new AiAsyncJobHandler(
                invocations, lifecycleService, profileResolver, outputValidator, objectMapper, clock
        );
        AsyncJob job = AsyncJob.create(
                1L, 1L, 7001L, AiAsyncJobHandler.JOB_TYPE, "ai_invocation", "9001",
                Map.of("invocationId", "9001"), 3, "idem-1", AsyncJobTriggerMode.SCHEDULED,
                0, null, "trace-ai", clock.instant()
        );
        when(lifecycleService.claimAsyncAttempt(any())).thenReturn(new AiInvocationClaimResult.Claimed(
                9001L, 1, clock.instant().plusSeconds(90)
        ));
        when(invocations.findById(1L, 1L, 9001L)).thenReturn(Optional.of(invocation()));
        when(lifecycleService.revealRequest(any())).thenReturn(objectMapper.readTree("""
                {
                  "modelProfileCode":"structured-default",
                  "modelName":"gpt-test",
                  "systemPrompt":"system",
                  "userPrompt":"user",
                  "temperature":0.1,
                  "maxOutputTokens":200,
                  "timeoutMillis":5000,
                  "outputJsonSchema":{"type":"object","required":["summary"]},
                  "retainResult":true
                }
                """));
        stubResolvedProfile();
        when(provider.generate(any())).thenReturn(new AiModelResponse(
                "req-1", objectMapper.readTree("{\"summary\":\"ok\"}"), 12, 4
        ));

        handler.handle(job);

        ArgumentCaptor<AiModelRequest> requestCaptor = ArgumentCaptor.forClass(AiModelRequest.class);
        verify(provider).generate(requestCaptor.capture());
        JsonNode responseSchema = requestCaptor.getValue().responseSchema();
        assertThat(responseSchema).isNotNull();
        assertThat(responseSchema.path("required").get(0).asText()).isEqualTo("summary");
    }

    @Test
    void reclaimsPendingInvocationBeforeAsyncRetryAndCompletesCurrentAttempt() throws Exception {
        AiAsyncJobHandler handler = new AiAsyncJobHandler(
                invocations, lifecycleService, profileResolver, outputValidator, objectMapper, clock
        );
        AsyncJob job = AsyncJob.rehydrate(
                1L,
                1L,
                7001L,
                io.saasforge.asynctask.core.AsyncJobRequester.system(),
                AiAsyncJobHandler.JOB_TYPE,
                "ai_invocation",
                "9001",
                Map.of("invocationId", "9001"),
                3,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                "trace-ai",
                clock.instant().minusSeconds(60),
                List.of(),
                AsyncJobStatus.RUNNING,
                2,
                0,
                "",
                Map.of(),
                "AI_PROVIDER_BUSY",
                clock.instant(),
                clock.instant(),
                null,
                clock.instant(),
                2L
        );
        when(lifecycleService.claimAsyncAttempt(any())).thenReturn(new AiInvocationClaimResult.Claimed(
                9001L, 2, clock.instant().plusSeconds(90)
        ));
        when(invocations.findById(1L, 1L, 9001L)).thenReturn(Optional.of(invocation(2)));
        when(lifecycleService.revealRequest(any())).thenReturn(objectMapper.readTree("""
                {
                  "modelProfileCode":"structured-default",
                  "modelName":"gpt-test",
                  "systemPrompt":"system",
                  "userPrompt":"user",
                  "temperature":0.1,
                  "maxOutputTokens":200,
                  "timeoutMillis":5000,
                  "outputJsonSchema":{"type":"object"}
                }
                """));
        stubResolvedProfile();
        when(provider.generate(any())).thenReturn(new AiModelResponse(
                "req-2", objectMapper.readTree("{\"summary\":\"ok\"}"), 12, 4
        ));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        ArgumentCaptor<AiInvocationLifecycleCommands.ClaimAsyncAttempt> claimCaptor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.ClaimAsyncAttempt.class);
        verify(lifecycleService).claimAsyncAttempt(claimCaptor.capture());
        assertThat(claimCaptor.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(claimCaptor.getValue().tenantId()).isEqualTo(1L);
        assertThat(claimCaptor.getValue().invocationId()).isEqualTo(9001L);
        assertThat(claimCaptor.getValue().asyncJobId()).isEqualTo(7001L);
        ArgumentCaptor<AiInvocationLifecycleCommands.Complete> completeCaptor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.Complete.class);
        verify(lifecycleService).complete(completeCaptor.capture());
        assertThat(completeCaptor.getValue().expectedAttemptNo()).isEqualTo(2);
    }

    @Test
    void logsProviderFailureAndStoresDiagnosticSummary(CapturedOutput output) throws Exception {
        AiAsyncJobHandler handler = new AiAsyncJobHandler(
                invocations, lifecycleService, profileResolver, outputValidator, objectMapper, clock
        );
        AsyncJob job = AsyncJob.create(
                1L, 1L, 7001L, AiAsyncJobHandler.JOB_TYPE, "ai_invocation", "9001",
                Map.of("invocationId", "9001"), 3, "idem-1", AsyncJobTriggerMode.SCHEDULED,
                0, null, "trace-ai", clock.instant()
        );
        String providerMessage = "managed function rejected with raw provider detail";
        when(lifecycleService.claimAsyncAttempt(any())).thenReturn(new AiInvocationClaimResult.Claimed(
                9001L, 1, clock.instant().plusSeconds(90)
        ));
        when(invocations.findById(1L, 1L, 9001L)).thenReturn(Optional.of(invocation()));
        when(lifecycleService.revealRequest(any())).thenReturn(objectMapper.readTree("""
                {
                  "modelProfileCode":"structured-default",
                  "modelName":"gpt-test",
                  "systemPrompt":"system",
                  "userPrompt":"user",
                  "temperature":0.1,
                  "maxOutputTokens":200,
                  "timeoutMillis":5000,
                  "outputJsonSchema":{"type":"object"}
                }
                """));
        stubResolvedProfile();
        when(provider.generate(any())).thenThrow(new ProviderException(
                "AI_INVOCATION_FAILED",
                providerMessage,
                false,
                new IllegalArgumentException("original managed function exception")
        ));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.errorMessage()).isEqualTo("AI_INVOCATION_FAILED: " + providerMessage);
        ArgumentCaptor<AiInvocationLifecycleCommands.Fail> failCaptor =
                ArgumentCaptor.forClass(AiInvocationLifecycleCommands.Fail.class);
        verify(lifecycleService).permanentFailure(failCaptor.capture());
        JsonNode summary = objectMapper.readTree(failCaptor.getValue().resultSummaryPayload());
        assertThat(summary.get("errorCode").asText()).isEqualTo("AI_INVOCATION_FAILED");
        assertThat(summary.get("errorMessage").asText()).isEqualTo(providerMessage);
        assertThat(summary.get("exceptionType").asText()).isEqualTo(ProviderException.class.getName());
        assertThat(summary.get("causeMessage").asText()).isEqualTo("original managed function exception");
        assertThat(output).contains(providerMessage);
        assertThat(output).contains("original managed function exception");
    }

    @Test
    void includesCauseInGenericInvocationFailureMessage() throws Exception {
        AiAsyncJobHandler handler = new AiAsyncJobHandler(
                invocations, lifecycleService, profileResolver, outputValidator, objectMapper, clock
        );
        AsyncJob job = AsyncJob.create(
                1L, 1L, 7001L, AiAsyncJobHandler.JOB_TYPE, "ai_invocation", "9001",
                Map.of("invocationId", "9001"), 3, "idem-1", AsyncJobTriggerMode.SCHEDULED,
                0, null, "trace-ai", clock.instant()
        );
        when(lifecycleService.claimAsyncAttempt(any())).thenReturn(new AiInvocationClaimResult.Claimed(
                9001L, 1, clock.instant().plusSeconds(90)
        ));
        when(invocations.findById(1L, 1L, 9001L)).thenReturn(Optional.of(invocation()));
        when(lifecycleService.revealRequest(any())).thenReturn(objectMapper.readTree("""
                {
                  "modelProfileCode":"structured-default",
                  "modelName":"gpt-test",
                  "systemPrompt":"system",
                  "userPrompt":"user",
                  "temperature":0.1,
                  "maxOutputTokens":200,
                  "timeoutMillis":5000,
                  "outputJsonSchema":{"type":"object"}
                }
                """));
        stubResolvedProfile();
        when(provider.generate(any())).thenThrow(new ProviderException(
                "AI_INVOCATION_FAILED",
                "AI invocation failed",
                false,
                new IllegalArgumentException("managed function output is not valid json")
        ));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.errorMessage()).isEqualTo(
                "AI_INVOCATION_FAILED: AI invocation failed; cause=managed function output is not valid json"
        );
    }

    @Test
    void asyncHandlerUsesLifecycleAndExplicitModelInvocationContextInsteadOfPlaintextInputPayload() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/io/saasforge/ai/adapter/asynctask/AiAsyncJobHandler.java"
        ));

        assertThat(source).contains("AiInvocationLifecycleService");
        assertThat(source).contains("AiModelProfileCapabilityResolver");
        assertThat(source).contains("profileResolver.resolve");
        assertThat(source).contains("AiModelInvocationContext");
        assertThat(source).contains("job.sourceAppId()");
        assertThat(source).doesNotContain("readInput(execution.invocation.inputPayload())");
        assertThat(source).doesNotContain("execution.invocation.inputPayload()");
        assertThat(source).doesNotContain("SecurityContextHolder");
    }

    private AiInvocation invocation() {
        return invocation(1);
    }

    private AiInvocation invocation(int attemptNo) {
        return new AiInvocation(9001L, 1L, 1L, 7001L, AiInvocationType.STRUCTURED_USE_CASE, "document-summary", "kyc", "100", 3, "openai-compatible", "gpt-test", "idem-1", AiInvocationStatus.RUNNING, attemptNo, clock.instant().plusSeconds(90), null, clock.instant(), new AiStoredPayload("request-payload", new AiPayloadDigest("a".repeat(64))
                ), null, null, null, "{}", null, null, (clock.instant()).plusSeconds(2592000), clock.instant(), null, clock.instant(), 0L, true);
    }

    private void stubResolvedProfile() {
        Set<AiProviderCapability> capabilities = Set.of(AiProviderCapability.STRUCTURED_OUTPUT);
        when(provider.providerCode()).thenReturn("openai-compatible");
        AiResolvedModelProfile resolvedProfile = new AiResolvedModelProfile(
                new AiModelProfile("structured-default", "openai-compatible", "gpt-test", 16000, 2000),
                provider,
                capabilities
        );
        when(profileResolver.resolve(1L, "structured-default")).thenReturn(resolvedProfile);
    }
}
