package io.saasforge.ai.application;

import io.saasforge.ai.adapter.payload.JsonAiInvocationPayloadCodec;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real lifecycle, exact JSON fingerprinting, and provider dispatch across catalog edits. */
class AiAcceptedRequestSnapshotTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final MutableClock clock = new MutableClock();
    private final Map<Long, AiInvocation> persisted = new LinkedHashMap<>();
    private final AiInvocationRepository repository = mock(AiInvocationRepository.class);
    private final AiUseCaseRepository useCases = mock(AiUseCaseRepository.class);
    private final AiPromptTemplateRepository templates = mock(AiPromptTemplateRepository.class);
    private final AtomicReference<AiModelProfile> catalog = new AtomicReference<>(profile("accepted-model", 200));
    private final List<AiModelRequest> requests = new ArrayList<>();
    private final AtomicReference<RuntimeException> providerFailure = new AtomicReference<>();
    private final AtomicReference<Boolean> enabled = new AtomicReference<>(true);
    private final AiModelProvider provider = new AiModelProvider() {
        @Override public String providerCode() { return "gateway"; }
        @Override public Set<AiProviderCapability> capabilities() { return Set.of(AiProviderCapability.STRUCTURED_OUTPUT, AiProviderCapability.MULTI_MESSAGE); }
        @Override public AiModelResponse generate(AiModelRequest request) {
            requests.add(request);
            var failure = providerFailure.getAndSet(null);
            if (failure != null) throw failure;
            return new AiModelResponse("response", json.createObjectNode().put("outcome", "FINAL")
                    .set("assistant", json.createObjectNode().put("summary", "ok")), 10, 5);
        }
    };
    private final AiModelProfileCapabilityResolver resolver = (appId, code) -> {
        if (!enabled.get()) throw new IllegalArgumentException("AI model profile is disabled");
        if (!"model".equals(code) && !"other".equals(code)) throw new IllegalArgumentException("unknown profile");
        return new AiResolvedModelProfile(new AiModelProfile(code, "gateway", catalog.get().modelName(), 16000,
                catalog.get().maxOutputTokens()), provider, provider.capabilities());
    };
    private AiInvocationLifecycleService lifecycle;
    private AiProperties properties;
    private GovernedModelTurnService governed;

    @BeforeEach void setup() {
        doAnswer(call -> { var value = call.getArgument(0, AiInvocation.class); persisted.put(value.id(), value); return null; })
                .when(repository).insert(any());
        when(repository.findByIdempotencyKey(anyLong(), anyLong(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> persisted.values().stream().filter(value -> Objects.equals(value.sourceAppId(), call.getArgument(0))
                        && Objects.equals(value.tenantId(), call.getArgument(1)) && value.invocationType() == call.getArgument(2)
                        && Objects.equals(value.useCaseCode(), call.getArgument(3)) && Objects.equals(value.bizType(), call.getArgument(4))
                        && Objects.equals(value.bizId(), call.getArgument(5)) && Objects.equals(value.idempotencyKey(), call.getArgument(6))).findFirst());
        when(repository.findByIdForUpdate(anyLong(), anyLong(), anyLong())).thenAnswer(call ->
                Optional.ofNullable(persisted.get(call.getArgument(2, Long.class)))
                        .filter(value -> value.sourceAppId().equals(call.getArgument(0)) && value.tenantId().equals(call.getArgument(1))));
        when(repository.updateIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            var value = call.getArgument(0, AiInvocation.class);
            var previous = persisted.get(value.id());
            if (previous == null || previous.versionNo() != call.getArgument(1, Long.class).longValue()) return false;
            persisted.put(value.id(), value); return true;
        });
        lifecycle = new AiInvocationLifecycleService(repository, new JsonAiInvocationPayloadCodec(json),
                new AiInvocationRetentionPolicy(Duration.ofDays(30)), clock, mock(AiInvocationDebugRepository.class), null);
        properties = new AiProperties(); properties.setRequestTimeout(Duration.ofSeconds(5));
        governed = governed(Duration.ofSeconds(5));
    }

    @Test void structuredCompletedReplayAndQueuedResubmitRetainAcceptedSnapshotsAfterCatalogEdit() {
        var sync = structured();
        var queued = sync;
        var command = structuredCommand(1L, "same", "input");
        var completed = sync.execute(command);
        var submitted = queued.execute(structuredCommand(1L, "queued", "input", AiExecutionMode.ASYNC));
        var original = new LinkedHashMap<>(persisted);
        catalog.set(profile("edited-model", 50)); properties.setRequestTimeout(Duration.ofSeconds(9));

        assertThatCode(() -> sync.execute(command)).doesNotThrowAnyException();
        assertThat(sync.execute(command).invocationId()).isEqualTo(completed.invocationId());
        assertThat(queued.execute(structuredCommand(1L, "queued", "input", AiExecutionMode.ASYNC)).invocationId()).isEqualTo(submitted.invocationId());
        assertThat(requests).hasSize(1);
        assertThat(persisted.get(completed.invocationId()).requestPayload()).isEqualTo(original.get(completed.invocationId()).requestPayload());
        assertThat(persisted.get(submitted.invocationId()).requestPayload()).isEqualTo(original.get(submitted.invocationId()).requestPayload());
        assertThatThrownBy(() -> sync.execute(structuredCommand(1L, "same", "changed"))).hasMessage("AI_IDEMPOTENCY_CONFLICT");
        sync.execute(structuredCommand(1L, "new", "input"));
        assertThat(requests.getLast().modelName()).isEqualTo("edited-model");
        assertThat(requests.getLast().maxOutputTokens()).isEqualTo(50);
        assertThat(requests.getLast().timeout()).isEqualTo(Duration.ofSeconds(9));
    }

    @Test void governedRetryUsesAcceptedModelBudgetAndTimeoutWhileNewIdentityUsesCurrentCatalog() {
        providerFailure.set(new ProviderException("AI_PROVIDER_BUSY", "busy", true));
        var command = governedCommand(1L, "same", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null);
        var first = governed.execute(command);
        assertThat(first.retryable()).isTrue();
        var accepted = persisted.get(first.invocationId()).requestPayload();
        clock.advance(Duration.ofSeconds(31)); catalog.set(profile("edited-model", 50));
        var changedRuntime = governed(Duration.ofSeconds(9));

        assertThatCode(() -> changedRuntime.execute(command)).doesNotThrowAnyException();
        assertThat(requests).hasSize(2);
        assertThat(requests.getLast().modelName()).isEqualTo("accepted-model");
        assertThat(requests.getLast().maxOutputTokens()).isEqualTo(200);
        assertThat(requests.getLast().timeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(persisted.get(first.invocationId()).requestPayload()).isEqualTo(accepted);
        assertThat(persisted.get(first.invocationId()).modelName()).isEqualTo("accepted-model");
        changedRuntime.execute(governedCommand(1L, "new", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null));
        assertThat(requests.getLast().modelName()).isEqualTo("edited-model");
        assertThat(requests.getLast().maxOutputTokens()).isEqualTo(50);
        assertThat(requests.getLast().timeout()).isEqualTo(Duration.ofSeconds(9));
    }

    @Test void changedCallerInputsStillConflictIncludingRawLimitsThatClampToSameBudget() {
        var schema = json.createObjectNode();
        governed.execute(governedCommand(1L, "identity", "input", 500, 0.1, "model", schema, List.of(), null));
        var tool = new AiToolDefinition("tool", 1, "tool", json.createObjectNode());
        for (var changed : List.of(
                governedCommand(1L, "identity", "changed", 500, 0.1, "model", schema, List.of(), null),
                governedCommand(1L, "identity", "input", 501, 0.1, "model", schema, List.of(), null),
                governedCommand(1L, "identity", "input", 500, 0.2, "model", schema, List.of(), null),
                governedCommand(1L, "identity", "input", 500, 0.1, "other", schema, List.of(), null),
                governedCommand(1L, "identity", "input", 500, 0.1, "model", json.createObjectNode().put("type", "object"), List.of(), null),
                governedCommand(1L, "identity", "input", 500, 0.1, "model", schema, List.of(tool), null),
                governedCommand(1L, "identity", "input", 500, 0.1, "model", schema, List.of(), Duration.ofSeconds(5)))) {
            assertThatThrownBy(() -> governed.execute(changed)).hasMessage("AI_IDEMPOTENCY_CONFLICT");
        }
        assertThat(requests).hasSize(1);
    }

    @Test void acceptedLookupRemainsAppScopedAndCurrentDisabledModelCannotReplay() {
        var first = governed.execute(governedCommand(1L, "identity", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null));
        catalog.set(profile("app-two-model", 100));
        var second = governed.execute(governedCommand(2L, "identity", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null));
        assertThat(second.invocationId()).isNotEqualTo(first.invocationId());
        assertThat(requests.getLast().modelName()).isEqualTo("app-two-model");
        enabled.set(false);
        assertThatThrownBy(() -> governed.execute(governedCommand(1L, "identity", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null)))
                .hasMessageContaining("disabled");
        assertThat(requests).hasSize(2);
    }

    @Test void expiredRedactedAndFailedSnapshotsRemainTerminalWithoutDispatchingExpiredBody() {
        var successCommand = governedCommand(1L, "redacted", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null);
        var succeeded = governed.execute(successCommand);
        var original = persisted.get(succeeded.invocationId());
        persisted.put(original.id(), new AiInvocation(original.id(), original.sourceAppId(), original.tenantId(), original.asyncJobId(),
                original.invocationType(), original.useCaseCode(), original.bizType(), original.bizId(), original.templateVersion(),
                original.providerCode(), original.modelName(), original.idempotencyKey(), original.status(), original.attemptCount(),
                original.leaseExpiresAt(), original.nextAttemptAt(), original.lastAttemptAt(), original.requestPayload(), original.requestRedactedAt(),
                new io.saasforge.ai.core.AiStoredPayload(null, original.responsePayload().fingerprint()), clock.instant(),
                original.resultSummaryPayload(), original.providerRequestId(), original.providerErrorCode(), original.retentionExpiresAt(),
                original.createdAt(), original.completedAt(), original.updatedAt(), original.versionNo(), original.expiredReclaimAllowed()));
        providerFailure.set(new ProviderException("AI_PROVIDER_DENIED", "denied", false));
        var failureCommand = governedCommand(1L, "failed", "input", 500, 0.1, "model", json.createObjectNode(), List.of(), null);
        var failed = governed.execute(failureCommand);
        clock.advance(Duration.ofDays(31));

        assertThatCode(() -> governed.execute(successCommand)).doesNotThrowAnyException();
        assertThat(governed.execute(successCommand).status()).isEqualTo(GovernedModelTurnResult.Status.REDACTED);
        assertThatCode(() -> governed.execute(failureCommand)).doesNotThrowAnyException();
        var replayedFailure = governed.execute(failureCommand);
        assertThat(replayedFailure.invocationId()).isEqualTo(failed.invocationId());
        assertThat(replayedFailure.status()).isEqualTo(GovernedModelTurnResult.Status.FAILED);
        assertThat(replayedFailure.idempotent()).isTrue();
        assertThat(requests).hasSize(2);
        assertThatThrownBy(() -> governed.execute(governedCommand(1L, "redacted", "changed", 500, 0.1, "model", json.createObjectNode(), List.of(), null)))
                .hasMessage("AI_IDEMPOTENCY_CONFLICT");
    }

    private GovernedModelTurnService governed(Duration timeout) {
        return new GovernedModelTurnService(resolver, lifecycle, new AiPlannerEnvelopeCodec(json, new NetworkntAiOutputValidator(json)), json, timeout);
    }
    private AiExecutionService structured() {
        when(useCases.findEffectiveEnabled(anyLong(), anyLong(), any())).thenAnswer(call -> Optional.of(new AiUseCase(10L, call.getArgument(0), null,
                call.getArgument(2), "scenario-async".equals(call.getArgument(2)) ? AiExecutionMode.ASYNC : AiExecutionMode.SYNC, false, null, "model", 1, true, 77L, 77L, clock.instant(), clock.instant(), 0L)));
        when(templates.findEffectiveActive(anyLong(), anyLong(), any(), any(Integer.class))).thenAnswer(call -> Optional.of(new AiPromptTemplate(11L,
                call.getArgument(0), null, call.getArgument(2), 1, "system", "{{input}}", "{\"type\":\"object\",\"properties\":{\"input\":{\"type\":\"string\"}}}",
                "{}", BigDecimal.valueOf(0.1), 500, AiPromptTemplate.Status.ACTIVE, 77L, 77L, clock.instant(), clock.instant(), 0L)));
        var async = mock(AsyncJobService.class);
        when(async.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class))).thenAnswer(call ->
                AsyncJob.create(call.getArgument(0), 7001L, call.getArgument(1), "trace", clock.instant()));
        return new AiExecutionService(useCases, templates, lifecycle, resolver, new NetworkntAiOutputValidator(json), json, clock, properties, async);
    }
    private ExecuteAiUseCaseCommand structuredCommand(Long app, String key, String input) {
        return structuredCommand(app, key, input, AiExecutionMode.SYNC);
    }
    private ExecuteAiUseCaseCommand structuredCommand(Long app, String key, String input, AiExecutionMode mode) {
        return new ExecuteAiUseCaseCommand(context(app), mode == AiExecutionMode.ASYNC ? "scenario-async" : "scenario-sync",
                Map.of("input", json.getNodeFactory().textNode(input)), "biz", "one", key);
    }
    private ExecuteGovernedModelTurnCommand governedCommand(Long app, String key, String input, int output, double temperature,
            String code, JsonNode schema, List<AiToolDefinition> tools, Duration timeout) {
        return new ExecuteGovernedModelTurnCommand(context(app), code, List.of(AiMessage.userText(input)), schema, tools,
                AiToolChoiceMode.NONE, temperature, output, "biz", "one", key, timeout);
    }
    private static AiModelProfile profile(String name, int output) { return new AiModelProfile("model", "gateway", name, 16000, output); }
    private static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(101L, "tenant", "ADMIN", "Tenant", 0L), new AppContext(app, "app-" + app, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 77L, "Actor", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace");
    }
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-10-15T01:00:00Z");
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
