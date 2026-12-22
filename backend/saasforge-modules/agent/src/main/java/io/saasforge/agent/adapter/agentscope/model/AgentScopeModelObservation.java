package io.saasforge.agent.adapter.agentscope.model;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.runtime.AgentMonotonicTimeSource;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.application.telemetry.AgentMetricsAfterCommit;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMeasuredModelUsage;
import io.saasforge.agent.port.runtime.AgentNativeModelReservation;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.runtime.ReleaseAgentModelTurnCommand;
import io.saasforge.agent.port.runtime.ReserveAgentNativeModelCall;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.application.AiInvocationClaimResult;
import io.saasforge.ai.application.AiInvocationLifecycleCommands;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiStreamAccounting;
import io.saasforge.ai.port.AiUsageEvidence;
import io.saasforge.security.SecurityContext;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.util.JsonUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Durable observation and accounting for one provider attempt. Does not select the next agent
 * action.
 */
public final class AgentScopeModelObservation {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final Logger LOG = LoggerFactory.getLogger(AgentScopeModelObservation.class);
    private final Factory factory;
    private final AgentScopeInvocation invocation;
    private final AgentRunStep step;
    private final AiInvocationClaimResult.Claimed claim;
    private final AgentNativeModelReservation reservation;
    private final long startedNanos;
    private final AgentScopeModelPurpose purpose;
    private final String providerCode;
    private final AtomicBoolean finished = new AtomicBoolean();
    private final List<JsonNode> responses = new ArrayList<>();
    private AiUsageEvidence usage = AiUsageEvidence.unknown();
    private long outputBytes;
    private String providerRequestId;

    private AgentScopeModelObservation(
            Factory factory,
            AgentScopeInvocation invocation,
            AgentRunStep step,
            AiInvocationClaimResult.Claimed claim,
            AgentNativeModelReservation reservation,
            AgentScopeModelPurpose purpose,
            String providerCode) {
        this.factory = factory;
        this.invocation = invocation;
        this.step = step;
        this.claim = claim;
        this.reservation = reservation;
        this.purpose = purpose;
        this.providerCode = Objects.requireNonNull(providerCode);
        startedNanos = factory.monotonic.nanoTime();
    }

    public static final class HttpAttempt implements io.saasforge.common.http.ProviderHttpCredentials.Attempt {
        private final AgentScopeModelObservation observation;
        private HttpAttempt(AgentScopeModelObservation observation) { this.observation = observation; }
        public AgentScopeInvocation invocation() { return observation.invocation; }
        public Long observationId() { return observation.observationId(); }
        public AiInvocationClaimResult.Claimed claim() { return observation.claim; }
        public String reservationKey() { return observation.reservation.reservationKey(); }
        @Override public Long sourceAppId() { return invocation().run().scope().sourceAppId(); }
        @Override public Long tenantId() { return invocation().run().scope().tenantId(); }
        @Override public java.time.Instant deadline() { return claim().leaseExpiresAt(); }
    }

    HttpAttempt httpAttempt() { return new HttpAttempt(this); }

    public Long observationId() {
        return step.id();
    }

    public String attemptId() {
        return claim.invocationId() + ":" + claim.attemptNo();
    }

    public GenerateOptions options(GenerateOptions requested) {
        return boundOptions(requested, reservation);
    }

    private static GenerateOptions boundOptions(
            GenerateOptions requested, AgentNativeModelReservation reservation) {
        var safe =
                GenerateOptions.builder()
                        .parallelToolCalls(false)
                        .maxTokens(reservation.maxOutputTokens())
                        .executionConfig(
                                ExecutionConfig.builder()
                                        .maxAttempts(1)
                                        .timeout(Duration.ofMillis(reservation.timeoutMillis()))
                                        .build());
        if (requested != null) {
            safe.temperature(requested.getTemperature())
                    .topP(requested.getTopP())
                    .toolChoice(requested.getToolChoice())
                    .responseFormat(requested.getResponseFormat())
                    .parallelToolCalls(false);
            if (requested.getMaxTokens() != null)
                safe.maxTokens(
                        Math.max(
                                1,
                                Math.min(requested.getMaxTokens(), reservation.maxOutputTokens())));
        }
        return safe.build();
    }

    public Flux<ChatResponse> observe(Flux<ChatResponse> source) {
        return source.timeout(deadlineSignal(), ignored -> deadlineSignal())
                .doOnNext(this::received)
                .doOnComplete(() -> finish(null))
                .onErrorMap(
                        error ->
                                error instanceof AgentRuntimePolicyException
                                        ? error
                                        : new AgentRuntimePolicyException(
                                                error
                                                                instanceof
                                                                java.util.concurrent
                                                                        .TimeoutException
                                                        ? "AGENT_MODEL_TIMEOUT"
                                                        : "AGENT_MODEL_PROVIDER_FAILURE"))
                .doOnError(error -> finish(error.getMessage()))
                .doFinally(
                        signal -> {
                            if (signal == SignalType.CANCEL) {
                                try {
                                    finish("AGENT_MODEL_CANCELLED");
                                } catch (RuntimeException ex) {
                                    // Durable UNCERTAIN reservations already exist. Recovery must
                                    // reconcile this observation.
                                    LOG.warn(
                                            "Agent model cancellation accounting incomplete:"
                                                    + " observationId={}",
                                            step.id());
                                }
                            }
                        });
    }

    private Mono<Long> deadlineSignal() {
        return Mono.defer(
                () ->
                        Mono.delay(
                                Duration.ofNanos(
                                        Math.max(
                                                0,
                                                Duration.ofMillis(reservation.timeoutMillis())
                                                                .toNanos()
                                                        - (factory.monotonic.nanoTime()
                                                                - startedNanos)))));
    }

    private synchronized void received(ChatResponse response) {
        if (finished.get()) return;
        var measured = response.getUsage();
        if (measured != null) {
            var next = new AiUsageEvidence(measured.getInputTokens(), measured.getOutputTokens());
            if (usage.known() && !next.equals(usage))
                throw new AgentRuntimePolicyException("AGENT_MODEL_USAGE_INVALID");
            if (!usage.known()) {
                // Persist the measured aggregate before exposing the response to SDK callbacks.
                // A later crash can settle this exact attempt without IM output or SDK replay.
                factory.transactions.execute(
                        status -> {
                            factory.lifecycle.recordStreamUsage(
                                    invocation.run().scope().sourceAppId(),
                                    invocation.run().scope().tenantId(),
                                    claim.invocationId(),
                                    claim.attemptNo(),
                                    next);
                            return null;
                        });
            }
            usage = next;
        }
        String encoded = JsonUtils.getJsonCodec().toJson(response);
        outputBytes = Math.addExact(outputBytes, encoded.getBytes(StandardCharsets.UTF_8).length);
        if (outputBytes > reservation.maxOutputBytes())
            throw new AgentRuntimePolicyException("AGENT_OUTPUT_LIMIT_EXCEEDED");
        try {
            responses.add(JSON.readTree(encoded));
        } catch (RuntimeException ex) {
            throw new AgentRuntimePolicyException("AGENT_MODEL_RESPONSE_INVALID");
        }
        providerRequestId = response.getId();
    }

    private synchronized void finish(String failure) {
        if (!finished.compareAndSet(false, true)) return;
        boolean exceeded =
                Boolean.TRUE.equals(
                        factory.transactions.execute(
                                status -> {
                                    var scope = invocation.run().scope();
                                    var now = factory.clock.instant();
                                    var measured =
                                            EnumSet.of(
                                                    AgentBudgetUnit.MODEL_TURN,
                                                    AgentBudgetUnit.WALL_CLOCK_MILLISECOND,
                                                    AgentBudgetUnit.OUTPUT_BYTE);
                                    var amounts =
                                            new EnumMap<AgentBudgetUnit, BigDecimal>(
                                                    AgentBudgetUnit.class);
                                    amounts.put(AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE);
                                    amounts.put(
                                            AgentBudgetUnit.WALL_CLOCK_MILLISECOND,
                                            BigDecimal.valueOf(
                                                    Math.max(
                                                            0,
                                                            java.util.concurrent.TimeUnit
                                                                    .NANOSECONDS
                                                                    .toMillis(
                                                                            factory.monotonic
                                                                                            .nanoTime()
                                                                                    - startedNanos))));
                                    amounts.put(
                                            AgentBudgetUnit.OUTPUT_BYTE,
                                            BigDecimal.valueOf(outputBytes));
                                    if (usage.known()) {
                                        measured.add(AgentBudgetUnit.INPUT_TOKEN);
                                        measured.add(AgentBudgetUnit.OUTPUT_TOKEN);
                                        amounts.put(
                                                AgentBudgetUnit.INPUT_TOKEN,
                                                BigDecimal.valueOf(usage.promptTokens()));
                                        amounts.put(
                                                AgentBudgetUnit.OUTPUT_TOKEN,
                                                BigDecimal.valueOf(usage.completionTokens()));
                                    }
                                    var settlement =
                                            factory.governance.reconcileModelTurn(
                                                    new AgentMeasuredModelUsage(
                                                            scope,
                                                            invocation.run().id(),
                                                            step.id(),
                                                            reservation.reservationKey(),
                                                            claim.invocationId(),
                                                            new AgentUsageDelta(amounts),
                                                            "native:" + attemptId(),
                                                            measured));
                                    ObjectNode summary = JSON.createObjectNode();
                                    summary.put("observationId", step.id().toString());
                                    summary.put("attemptId", attemptId());
                                    summary.put("purpose", purpose.name());
                                    summary.put("usageAttemptNo", claim.attemptNo());
                                    summary.set(
                                            "streamAccounting",
                                            JSON.valueToTree(new AiStreamAccounting(usage, true)));
                                    boolean overrun = !settlement.overrunUnits().isEmpty();
                                    if (failure == null) {
                                        var body = JSON.createObjectNode();
                                        body.set("responses", JSON.valueToTree(responses));
                                        factory.lifecycle.complete(
                                                new AiInvocationLifecycleCommands.Complete(
                                                        scope.sourceAppId(),
                                                        scope.tenantId(),
                                                        claim.invocationId(),
                                                        claim.attemptNo(),
                                                        body,
                                                        summary.toString(),
                                                        providerRequestId));
                                    } else {
                                        factory.lifecycle.permanentFailure(
                                                new AiInvocationLifecycleCommands.Fail(
                                                        scope.sourceAppId(),
                                                        scope.tenantId(),
                                                        claim.invocationId(),
                                                        claim.attemptNo(),
                                                        failure,
                                                        summary.toString(),
                                                        Duration.ZERO));
                                    }
                                    var current =
                                            factory.steps.findById(scope, step.id()).orElseThrow();
                                    if (!current.status().isTerminal()) {
                                        var terminal =
                                                "AGENT_MODEL_CANCELLED".equals(failure)
                                                        ? current.cancel(now)
                                                        : failure != null || overrun
                                                                ? current.fail(
                                                                        failure == null
                                                                                ? "AGENT_USAGE_LIMIT_EXCEEDED"
                                                                                : failure,
                                                                        now)
                                                                : current.succeed(now);
                                        if (!factory.steps.updateIfVersionMatches(
                                                terminal, current.versionNo()))
                                            throw new AgentRuntimePolicyException(
                                                    "AGENT_OBSERVATION_CONFLICT");
                                        long inputTokens = usage.known() ? usage.promptTokens() : 0;
                                        long outputTokens =
                                                usage.known() ? usage.completionTokens() : 0;
                                        Duration elapsed =
                                                Duration.ofNanos(
                                                        Math.max(
                                                                0,
                                                                factory.monotonic.nanoTime()
                                                                        - startedNanos));
                                        String outcome =
                                                "AGENT_MODEL_CANCELLED".equals(failure)
                                                        ? "cancelled"
                                                        : failure != null || overrun
                                                                ? "failure"
                                                                : "success";
                                        AgentMetricsAfterCommit.record(
                                                () ->
                                                        factory.metrics.recordModelTurn(
                                                                providerCode,
                                                                outcome,
                                                                inputTokens,
                                                                outputTokens,
                                                                elapsed));
                                    }
                                    return overrun;
                                }));
        if (exceeded && failure == null)
            throw new AgentRuntimePolicyException("AGENT_USAGE_LIMIT_EXCEEDED");
    }

    public static final class Factory {
        private final AgentRuntimeGovernancePort governance;
        private final AgentRunStepRepository steps;
        private final AiInvocationLifecycleService lifecycle;
        private final AgentSessionLeaseRepository leases;
        private final AgentReleaseRepository releases;
        private final AiModelProfileRegistry profiles;
        private final TransactionOperations transactions;
        private final Supplier<Long> ids;
        private final Clock clock;
        private final AgentMonotonicTimeSource monotonic;
        private final AgentMetrics metrics;

        public Factory(
                AgentRuntimeGovernancePort governance,
                AgentRunStepRepository steps,
                AiInvocationLifecycleService lifecycle,
                AgentSessionLeaseRepository leases,
                AgentReleaseRepository releases,
                AiModelProfileRegistry profiles,
                TransactionOperations transactions,
                Supplier<Long> ids,
                Clock clock,
                AgentMonotonicTimeSource monotonic) {
            this(
                    governance,
                    steps,
                    lifecycle,
                    leases,
                    releases,
                    profiles,
                    transactions,
                    ids,
                    clock,
                    monotonic,
                    AgentMetrics.noop());
        }

        public Factory(
                AgentRuntimeGovernancePort governance,
                AgentRunStepRepository steps,
                AiInvocationLifecycleService lifecycle,
                AgentSessionLeaseRepository leases,
                AgentReleaseRepository releases,
                AiModelProfileRegistry profiles,
                TransactionOperations transactions,
                Supplier<Long> ids,
                Clock clock,
                AgentMonotonicTimeSource monotonic,
                AgentMetrics metrics) {
            this.metrics = Objects.requireNonNull(metrics);
            this.governance = Objects.requireNonNull(governance);
            this.steps = Objects.requireNonNull(steps);
            this.lifecycle = Objects.requireNonNull(lifecycle);
            this.leases = Objects.requireNonNull(leases);
            this.releases = Objects.requireNonNull(releases);
            this.profiles = Objects.requireNonNull(profiles);
            this.transactions = Objects.requireNonNull(transactions);
            this.ids = Objects.requireNonNull(ids);
            this.clock = Objects.requireNonNull(clock);
            this.monotonic = Objects.requireNonNull(monotonic);
        }

        public AgentScopeModelObservation begin(
                AgentScopeInvocation invocation,
                SecurityContext current,
                List<Msg> messages,
                List<ToolSchema> tools,
                GenerateOptions options,
                AgentScopeModelPurpose purpose,
                io.saasforge.ai.core.AiModelProfile requestProfile) {
            return leases.withActiveLease(
                    invocation.lease(),
                    () -> {
                        var run = invocation.run();
                        var scope = run.scope();
                        // Lock the full dependency graph first. A retired root also fails that
                        // check, but callers need the specific release error in that case.
                        boolean directoryBlocked = leases.directoryBlocked(invocation.lease());
                        var release =
                                releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(
                                                        scope.sourceAppId(), scope.tenantId())),
                                                run.agentReleaseId())
                                        .orElseThrow(() -> new AgentRuntimePolicyException(
                                                "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE"));
                        if (release.status() != AgentReleaseStatus.ACTIVE
                                && !(release.status() == AgentReleaseStatus.STAGED
                                        && run.executionPurpose()
                                                != AgentExecutionPurpose.PRODUCTION))
                            throw new AgentRuntimePolicyException("AGENT_RELEASE_NOT_EXECUTABLE");
                        if (directoryBlocked) {
                            throw new AgentRuntimePolicyException("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
                        }
                        String profileCode = release.content().modelProfileCode();
                        var currentProfile = profiles.resolve(scope.sourceAppId(), profileCode);
                        var profile = Objects.requireNonNull(requestProfile, "requestProfile");
                        if (!profileCode.equals(profile.code()) || !profileCode.equals(currentProfile.code()))
                            throw new AgentRuntimePolicyException("AGENT_MODEL_PROFILE_UNSUPPORTED");
                        Long id = ids.get();
                        String key = "native-model:" + run.id() + ":" + id;
                        var step =
                                AgentRunStep.pending(
                                                id,
                                                scope,
                                                run.id(),
                                                steps.nextObservationNumber(scope, run.id()),
                                                AgentRunStepType.MODEL,
                                                key,
                                                clock.instant())
                                        .start(clock.instant());
                        steps.insert(step);
                        ObjectNode request = AgentScopeModelRequest.create(
                                invocation, id, messages, tools, options, purpose);
                        var reservation =
                                governance.reserveNativeModelCall(
                                        new ReserveAgentNativeModelCall(
                                                current,
                                                run,
                                                release,
                                                id,
                                                key,
                                                AgentScopeModelRequest.estimateInputTokens(request, messages,
                                                        profile, invocation.lease().sessionId()),
                                                profile.maxInputTokens(),
                                                profile.maxOutputTokens()));
                        try {
                            request.set(
                                    "effectiveOptions",
                                    JSON.readTree(
                                            JsonUtils.getJsonCodec()
                                                    .toJson(boundOptions(options, reservation))));
                        } catch (RuntimeException ex) {
                            throw new AgentRuntimePolicyException("AGENT_MODEL_REQUEST_INVALID");
                        }
                        AgentScopeModelRequest.requireBoundedRequest(request);
                        var claimed =
                                lifecycle.claimOrReplay(
                                        new AiInvocationLifecycleCommands.CreateOrClaim(
                                                scope.sourceAppId(),
                                                scope.tenantId(),
                                                AiInvocationType.AGENT_MODEL_TURN,
                                                null,
                                                "AGENT_RUN",
                                                run.id().toString(),
                                                null,
                                                profile.providerCode(),
                                                profile.modelName(),
                                                key,
                                                request,
                                                Duration.ofMillis(reservation.timeoutMillis()),
                                                false));
                        if (!(claimed instanceof AiInvocationClaimResult.Claimed claim))
                            throw new AgentRuntimePolicyException("AGENT_MODEL_OUTCOME_UNKNOWN");
                        governance.holdUncertainModelTurn(
                                new ReleaseAgentModelTurnCommand(
                                        current,
                                        scope,
                                        run.id(),
                                        id,
                                        key,
                                        "DISPATCH",
                                        "dispatch:" + id));
                        return new AgentScopeModelObservation(
                                this,
                                invocation,
                                step,
                                claim,
                                reservation,
                                purpose,
                                profile.providerCode());
                    });
        }
    }
}
