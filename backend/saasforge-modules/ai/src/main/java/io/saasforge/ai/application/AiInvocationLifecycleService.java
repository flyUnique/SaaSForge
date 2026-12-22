package io.saasforge.ai.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiInvocationAttempt;
import io.saasforge.ai.core.AiInvocationAttemptStatus;
import io.saasforge.ai.core.AiInvocationDebugSnapshot;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationDebugRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public class AiInvocationLifecycleService {

    private final AiInvocationRepository repository;
    private final AiInvocationPayloadCodec payloadCodec;
    private final AiInvocationRetentionPolicy retentionPolicy;
    private final AiInvocationDebugRepository debugRepository;
    private final AiInvocationDebugSnapshotFactory debugSnapshotFactory;
    private final Clock clock;

    public AiInvocationLifecycleService(
            AiInvocationRepository repository,
            AiInvocationPayloadCodec payloadCodec,
            AiInvocationRetentionPolicy retentionPolicy,
            Clock clock,
            AiInvocationDebugRepository debugRepository,
            AiInvocationDebugSnapshotFactory debugSnapshotFactory
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.payloadCodec = Objects.requireNonNull(payloadCodec, "payloadCodec must not be null");
        this.retentionPolicy = Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.debugRepository = Objects.requireNonNull(debugRepository, "debugRepository must not be null");
        this.debugSnapshotFactory = debugSnapshotFactory;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<AiInvocation> findModelTurn(ExecuteGovernedModelTurnCommand command) {
        return findModelTurn(command.context().appId(), command.context().tenantId(), command.bizType(),
                command.bizId(), command.idempotencyKey());
    }

    @Transactional(readOnly = true)
    public java.util.Optional<AiInvocation> findModelTurn(Long appId, Long tenantId, String bizType, String bizId, String key) {
        return repository.findByIdempotencyKey(appId, tenantId, AiInvocationType.AGENT_MODEL_TURN, null, bizType, bizId, key);
    }

    @Transactional
    public java.util.Optional<AiInvocationClaimResult> inspectResourceDispatch(AiInvocation invocation) {
        if (invocation.status() == io.saasforge.ai.core.AiInvocationStatus.RUNNING && !invocation.expiredReclaimAllowed()
                && (invocation.leaseExpiresAt() == null || !invocation.leaseExpiresAt().isAfter(clock.instant()))) {
            return java.util.Optional.of(classifyOrClaim(invocation, new AiInvocationLifecycleCommands.CreateOrClaim(
                    invocation.sourceAppId(), invocation.tenantId(), invocation.invocationType(), invocation.useCaseCode(), invocation.bizType(),
                    invocation.bizId(), invocation.templateVersion(), invocation.providerCode(), invocation.modelName(), invocation.idempotencyKey(),
                    revealRequest(invocation), java.time.Duration.ofSeconds(1), false)));
        }
        return switch (invocation.status()) {
            case SUCCEEDED -> java.util.Optional.of(invocation.hasRetainedResult()
                    ? new AiInvocationClaimResult.Replay(invocation) : new AiInvocationClaimResult.RedactedReplay(invocation.id()));
            case FAILED -> java.util.Optional.of(new AiInvocationClaimResult.TerminalFailure(
                    invocation.id(), invocation.providerErrorCode(), invocation.resultSummaryPayload()));
            case RUNNING -> invocation.leaseExpiresAt() != null && invocation.leaseExpiresAt().isAfter(clock.instant())
                    ? java.util.Optional.of(new AiInvocationClaimResult.InProgress(invocation.id(), invocation.attemptCount(), invocation.leaseExpiresAt())) : java.util.Optional.empty();
            case PENDING -> invocation.nextAttemptAt() != null && invocation.nextAttemptAt().isAfter(clock.instant())
                    ? java.util.Optional.of(new AiInvocationClaimResult.InProgress(invocation.id(), invocation.attemptCount(), invocation.nextAttemptAt())) : java.util.Optional.empty();
        };
    }

    public void requireMatchingRequest(AiInvocation invocation, JsonNode requested) {
        verifyRequestFingerprint(invocation, requested);
    }

    @Transactional
    public AiInvocationClaimResult claimOrReplay(AiInvocationLifecycleCommands.CreateOrClaim command) {
        return claimRequest(command).result();
    }

    /** Resolves caller identity before returning the accepted provider request for dispatch. */
    @Transactional
    public AiInvocationRequestClaim claimRequest(AiInvocationLifecycleCommands.CreateOrClaim command) {
        Objects.requireNonNull(command, "command must not be null");
        var existing = repository.findByIdempotencyKey(command.sourceAppId(), command.tenantId(),
                command.invocationType(), command.useCaseCode(), command.bizType(), command.bizId(), command.idempotencyKey());
        if (existing.isEmpty()) {
            return new AiInvocationRequestClaim(createAndClaim(command), command.requestPayload());
        }
        AiInvocation invocation = existing.orElseThrow();
        JsonNode accepted = acceptedRequest(invocation, command.requestPayload());
        AiInvocationLifecycleCommands.CreateOrClaim normalized = command;
        if (isModelSnapshot(accepted)) {
            if (!invocation.providerCode().equals(command.providerCode())) {
                throw new IllegalArgumentException("AI_MODEL_PROVIDER_CHANGED");
            }
            normalized = new AiInvocationLifecycleCommands.CreateOrClaim(command.sourceAppId(), command.tenantId(),
                    command.invocationType(), command.useCaseCode(), command.bizType(), command.bizId(), command.templateVersion(),
                    command.providerCode(), accepted.path("modelName").asText(), command.idempotencyKey(), accepted,
                    java.time.Duration.ofMillis(accepted.path("timeoutMillis").asLong()).plusSeconds(30), command.allowExpiredReclaim());
        }
        return new AiInvocationRequestClaim(classifyOrClaim(invocation, normalized), accepted);
    }

    private JsonNode acceptedRequest(AiInvocation existing, JsonNode requested) {
        // Older or redacted payloads retain exact fingerprint checks; missing caller facts are never inferred.
        if (!isModelSnapshot(requested) || !existing.hasRetainedRequest()
                || existing.completedAt() != null && !existing.retentionExpiresAt().isAfter(clock.instant())) {
            return requested;
        }
        JsonNode accepted = revealRequest(existing);
        if (!isModelSnapshot(accepted)) return requested;
        var candidate = (tools.jackson.databind.node.ObjectNode) requested.deepCopy();
        for (String derived : java.util.List.of("modelName", "maxOutputTokens", "timeoutMillis")) {
            candidate.set(derived, accepted.path(derived));
        }
        // Every caller-controlled fact, including the unclamped limit and explicit timeout override, still matches.
        verifyRequestFingerprint(existing, candidate);
        return accepted;
    }

    private static boolean isModelSnapshot(JsonNode request) {
        return request.isObject() && request.path("requestSnapshotVersion").asInt() == 1
                && request.path("requestedMaxOutputTokens").isIntegralNumber()
                && request.path("requestedMaxOutputTokens").asInt() > 0;
    }

    /** Safe append-only accounting evidence for the exact dispatched attempt, including late failed-attempt facts. */
    @Transactional
    public void recordStreamUsage(Long appId, Long tenantId, Long invocationId, int attempt,
            io.saasforge.ai.port.AiUsageEvidence usage) {
        if (!usage.known()) { throw new IllegalArgumentException("aggregate usage must be measured"); }
        AiInvocation invocation = load(appId, tenantId, invocationId);
        if (invocation.attemptCount() != attempt || invocation.invocationType() != io.saasforge.ai.core.AiInvocationType.AGENT_MODEL_TURN) {
            throw new IllegalStateException("AI usage attempt is no longer current");
        }
        try {
            var mapper = new tools.jackson.databind.json.JsonMapper();
            var summary = (tools.jackson.databind.node.ObjectNode) mapper.readTree(invocation.resultSummaryPayload());
            var accounting = mapper.valueToTree(new io.saasforge.ai.port.AiStreamAccounting(usage, true));
            var previous = summary.get("streamAccounting");
            if (previous != null && previous.path("usage").path("promptTokens").isNumber() && !previous.equals(accounting)) {
                throw new IllegalStateException("AI usage evidence conflicts");
            }
            summary.set("streamAccounting", accounting);
            summary.put("usageAttemptNo", attempt);
            if (!repository.updateIfVersionMatches(invocation.withResultSummary(mapper.writeValueAsString(summary), clock.instant()), versionNo(invocation))) {
                throw new IllegalStateException("AI usage evidence lost persistence race");
            }
        } catch (tools.jackson.core.JacksonException invalid) { throw new IllegalStateException("AI usage summary invalid"); }
    }

    @Transactional
    public void attachAsyncJob(AiInvocationLifecycleCommands.AttachAsyncJob command) {
        AiInvocation invocation = load(command.sourceAppId(), command.tenantId(), command.invocationId());
        if (!repository.updateIfVersionMatches(invocation.withAsyncJobId(command.asyncJobId(), clock.instant()), invocation.versionNo())) {
            throw new IllegalStateException("AI async job binding lost persistence race");
        }
    }

    @Transactional
    public AiInvocationClaimResult claimAsyncAttempt(AiInvocationLifecycleCommands.ClaimAsyncAttempt command) {
        Objects.requireNonNull(command, "command must not be null");
        AiInvocation invocation = load(command.sourceAppId(), command.tenantId(), command.invocationId());
        if (invocation.asyncJobId() != null && !Objects.equals(invocation.asyncJobId(), command.asyncJobId())) {
            throw new IllegalArgumentException("AI invocation is bound to another async job");
        }
        return switch (invocation.status()) {
            case SUCCEEDED -> invocation.hasRetainedResult()
                    ? new AiInvocationClaimResult.Replay(invocation)
                    : new AiInvocationClaimResult.RedactedReplay(invocation.id());
            case FAILED -> new AiInvocationClaimResult.TerminalFailure(invocation.id(), invocation.providerErrorCode());
            case RUNNING -> {
                Instant now = clock.instant();
                AiInvocation bound = bindAsyncJobIfMissing(invocation, command.asyncJobId());
                if (bound.leaseExpiresAt() != null && bound.leaseExpiresAt().isAfter(now)) {
                    if (invocation.asyncJobId() == null) {
                        repository.updateIfVersionMatches(bound, versionNo(invocation));
                    }
                    yield new AiInvocationClaimResult.Claimed(
                            bound.id(),
                            bound.attemptCount(),
                            bound.leaseExpiresAt()
                    );
                }
                yield claim(bound, command.leaseDuration(), false);
            }
            case PENDING -> claim(bindAsyncJobIfMissing(invocation, command.asyncJobId()), command.leaseDuration(), false);
        };
    }

    @Transactional
    public Instant retryableFailure(AiInvocationLifecycleCommands.Fail command) {
        AiInvocation invocation = requireRunningAttempt(command.sourceAppId(), command.tenantId(), command.invocationId(), command.expectedAttemptNo());
        Instant now = clock.instant();
        Instant nextAttemptAt = now.plus(command.retryDelay());
        if (!repository.updateIfVersionMatches(
                invocation.retryableFailure(command.safeErrorCode(), command.resultSummaryPayload(), nextAttemptAt, now),
                versionNo(invocation)
        )) {
            throw new IllegalStateException("AI invocation retry scheduling lost persistence race");
        }
        finishAttempt(invocation, AiInvocationAttemptStatus.RETRYABLE_FAILED, null, command.safeErrorCode(),
                command.resultSummaryPayload(), now);
        return nextAttemptAt;
    }

    @Transactional
    public void asyncTerminalFailure(AiInvocationLifecycleCommands.AsyncTerminalFailure command) {
        Objects.requireNonNull(command, "command must not be null");
        terminalFailure(
                command.sourceAppId(),
                command.tenantId(),
                command.invocationId(),
                command.asyncJobId(),
                true,
                command.safeErrorCode(),
                command.resultSummaryPayload()
        );
    }

    private void terminalFailure(
            Long sourceAppId,
            Long tenantId,
            Long invocationId,
            Long asyncJobId,
            boolean bindAsyncJob,
            String safeErrorCode,
            String resultSummaryPayload
    ) {
        for (int retry = 0; retry < 3; retry++) {
            AiInvocation invocation = load(sourceAppId, tenantId, invocationId);
            if (bindAsyncJob && invocation.asyncJobId() != null && !Objects.equals(invocation.asyncJobId(), asyncJobId)) {
                throw new IllegalArgumentException("AI invocation is bound to another async job");
            }
            if (invocation.status() == AiInvocationStatus.SUCCEEDED || invocation.status() == AiInvocationStatus.FAILED) {
                return;
            }
            Instant now = clock.instant();
            AiInvocation target = bindAsyncJob ? bindAsyncJobIfMissing(invocation, asyncJobId) : invocation;
            AiInvocation failed = withTerminalRetention(target.failed(safeErrorCode, resultSummaryPayload, now), now);
            if (repository.updateIfVersionMatches(failed, versionNo(invocation))) {
                if (invocation.status() == AiInvocationStatus.RUNNING) {
                    finishAttempt(invocation, AiInvocationAttemptStatus.FAILED, null,
                            safeErrorCode, resultSummaryPayload, now);
                }
                return;
            }
        }
        throw new OptimisticLockingFailureException("AI invocation changed concurrently");
    }

    /**
     * Closes a non-terminal invocation that shares the lifecycle of an outer async job.
     * Agent model turns use the agent run job instead of creating a second AI-only job,
     * so terminal delivery failure must converge the linked invocation as well.
     */
    @Transactional
    public void asyncTerminalFailureForJob(
            Long sourceAppId,
            Long tenantId,
            Long asyncJobId,
            String safeErrorCode,
            String resultSummaryPayload
    ) {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(asyncJobId, "asyncJobId must not be null");
        String requiredSafeErrorCode = Objects.requireNonNull(safeErrorCode, "safeErrorCode must not be null");
        repository.findByAsyncJobId(sourceAppId, tenantId, asyncJobId)
                .ifPresent(invocation -> asyncTerminalFailure(
                        new AiInvocationLifecycleCommands.AsyncTerminalFailure(
                                sourceAppId,
                                tenantId,
                                invocation.id(),
                                asyncJobId,
                                requiredSafeErrorCode,
                                resultSummaryPayload
                        )
                ));
    }

    /**
     * Converges model turns that are owned by a business runtime instead of a dedicated AI async job.
     * The exact invocation type and business reference keep this operation inside the trusted scope.
     */
    @Transactional
    public void terminalFailureForBusinessReference(
            Long sourceAppId,
            Long tenantId,
            io.saasforge.ai.core.AiInvocationType invocationType,
            String bizType,
            String bizId,
            String safeErrorCode,
            String resultSummaryPayload
    ) {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(invocationType, "invocationType must not be null");
        Objects.requireNonNull(safeErrorCode, "safeErrorCode must not be null");
        repository.findByBusinessReference(
                        sourceAppId,
                        tenantId,
                        invocationType,
                        bizType,
                        bizId,
                        java.util.List.of(AiInvocationStatus.PENDING, AiInvocationStatus.RUNNING),
                        1000
                )
                .forEach(invocation -> terminalFailure(
                        sourceAppId,
                        tenantId,
                        invocation.id(),
                        null,
                        false,
                        safeErrorCode,
                        resultSummaryPayload
                ));
    }

    public JsonNode revealRequest(AiInvocation invocation) {
        if (invocation.completedAt() != null
                && !invocation.retentionExpiresAt().isAfter(clock.instant())) {
            throw new IllegalStateException("AI invocation request retention has expired");
        }
        return payloadCodec.decode(payloadContext(invocation, AiInvocationPayloadContext.Purpose.REQUEST), invocation.requestPayload());
    }

    public JsonNode revealResponse(AiInvocation invocation) {
        return payloadCodec.decode(payloadContext(invocation, AiInvocationPayloadContext.Purpose.RESPONSE), invocation.responsePayload());
    }

    private AiInvocationClaimResult createAndClaim(AiInvocationLifecycleCommands.CreateOrClaim command) {
        Instant now = clock.instant();
        Long invocationId = MybatisPlusIdGenerator.nextId();
        AiStoredPayload storedRequest = payloadCodec.encode(
                new AiInvocationPayloadContext(
                        command.sourceAppId(),
                        command.tenantId(),
                        invocationId,
                        command.invocationType(),
                        AiInvocationPayloadContext.Purpose.REQUEST
                ),
                command.requestPayload()
        );
        AiInvocation created = new AiInvocation(invocationId, command.sourceAppId(), command.tenantId(), null, command.invocationType(), command.useCaseCode(), command.bizType(), command.bizId(), command.templateVersion(), command.providerCode(), command.modelName(), command.idempotencyKey(), AiInvocationStatus.PENDING, 0, null, now, null, storedRequest, null, null, null, "{}", null, null, now.plus(retentionPolicy.governedResponseRetention()), now, null, now, 0L, true);
        created = created.withExpiredReclaimAllowed(command.allowExpiredReclaim(), now);
        repository.insert(created);
        if (debugSnapshotFactory != null && storedRequest.fingerprint() != null) {
            debugRepository.insertSnapshot(new AiInvocationDebugSnapshot(
                    MybatisPlusIdGenerator.nextId(), command.sourceAppId(), command.tenantId(), invocationId,
                    storedRequest.fingerprint().digest(),
                    debugSnapshotFactory.create(payloadContext(created, AiInvocationPayloadContext.Purpose.REQUEST),
                            command.requestPayload()),
                    now
            ));
        }
        return claim(created, command.leaseDuration(), command.allowExpiredReclaim());
    }

    private AiInvocationClaimResult classifyOrClaim(AiInvocation existing, AiInvocationLifecycleCommands.CreateOrClaim command) {
        verifyRequestFingerprint(existing, command.requestPayload());
        return switch (existing.status()) {
            case SUCCEEDED -> existing.hasRetainedResult()
                    ? new AiInvocationClaimResult.Replay(existing)
                    : new AiInvocationClaimResult.RedactedReplay(existing.id());
            case FAILED -> new AiInvocationClaimResult.TerminalFailure(existing.id(), existing.providerErrorCode(), existing.resultSummaryPayload());
            case RUNNING -> {
                Instant now = clock.instant();
                if (existing.leaseExpiresAt() != null && existing.leaseExpiresAt().isAfter(now)) {
                    yield new AiInvocationClaimResult.InProgress(existing.id(), existing.attemptCount(), existing.leaseExpiresAt());
                }
                if (!existing.expiredReclaimAllowed() || !command.allowExpiredReclaim()) {
                    String summary = existing.resultSummaryPayload().contains("\"streamAccounting\"") ? existing.resultSummaryPayload()
                            : "{\"status\":\"FAILED\",\"streamAccounting\":{\"usage\":{\"promptTokens\":null,\"completionTokens\":null},\"dispatched\":false}}";
                    AiInvocation failed = withTerminalRetention(existing.failed("AI_STREAM_OUTCOME_UNKNOWN", summary, now), now);
                    if (!repository.updateIfVersionMatches(failed, versionNo(existing))) {
                        throw new IllegalStateException("AI invocation expired stream claim lost race");
                    }
                    finishAttempt(existing, AiInvocationAttemptStatus.OUTCOME_UNKNOWN, null,
                            "AI_STREAM_OUTCOME_UNKNOWN", summary, now);
                    yield new AiInvocationClaimResult.TerminalFailure(existing.id(), "AI_STREAM_OUTCOME_UNKNOWN", summary);
                }
                yield claim(existing, command.leaseDuration(), command.allowExpiredReclaim());
            }
            case PENDING -> {
                Instant now = clock.instant();
                if (existing.nextAttemptAt() != null && existing.nextAttemptAt().isAfter(now)) {
                    yield new AiInvocationClaimResult.InProgress(existing.id(), existing.attemptCount(), existing.nextAttemptAt());
                }
                yield claim(existing, command.leaseDuration(), command.allowExpiredReclaim());
            }
        };
    }

    private void verifyRequestFingerprint(AiInvocation existing, JsonNode requestPayload) {
        if (existing.requestPayload() == null || existing.requestPayload().fingerprint() == null) {
            throw new IllegalStateException("AI invocation request fingerprint is missing");
        }
        AiPayloadDigest actual = payloadCodec.fingerprint(
                payloadContext(existing, AiInvocationPayloadContext.Purpose.REQUEST),
                requestPayload
        );
        if (!existing.requestPayload().fingerprint().equals(actual)) {
            throw new IllegalArgumentException("AI_IDEMPOTENCY_CONFLICT");
        }
    }

    private AiInvocationClaimResult claim(AiInvocation invocation, java.time.Duration leaseDuration, boolean allowExpiredReclaim) {
        Instant now = clock.instant();
        Instant leaseExpiresAt = now.plus(leaseDuration);
        AiInvocation claimed = invocation.withExpiredReclaimAllowed(allowExpiredReclaim, now)
                .running(invocation.attemptCount() + 1, leaseExpiresAt, now);
        if (repository.updateIfVersionMatches(claimed, versionNo(invocation))) {
            if (invocation.status() == AiInvocationStatus.RUNNING) {
                finishAttempt(invocation, AiInvocationAttemptStatus.OUTCOME_UNKNOWN, null,
                        "AI_ATTEMPT_LEASE_EXPIRED_RECLAIMED", invocation.resultSummaryPayload(), now);
            }
            debugRepository.startAttempt(new AiInvocationAttempt(
                    MybatisPlusIdGenerator.nextId(), invocation.sourceAppId(), invocation.tenantId(), invocation.id(),
                    claimed.attemptCount(), AiInvocationAttemptStatus.RUNNING, null, null, "{}", now, null, null
            ));
            return new AiInvocationClaimResult.Claimed(invocation.id(), claimed.attemptCount(), leaseExpiresAt);
        }
        AiInvocation reloaded = load(invocation.sourceAppId(), invocation.tenantId(), invocation.id());
        return reloaded.status() == AiInvocationStatus.RUNNING
                ? new AiInvocationClaimResult.InProgress(reloaded.id(), reloaded.attemptCount(), reloaded.leaseExpiresAt())
                : new AiInvocationClaimResult.TerminalFailure(reloaded.id(), reloaded.providerErrorCode());
    }

    private AiInvocation bindAsyncJobIfMissing(AiInvocation invocation, Long asyncJobId) {
        return invocation.asyncJobId() == null
                ? invocation.withAsyncJobId(asyncJobId, clock.instant())
                : invocation;
    }

    @Transactional
    public void complete(AiInvocationLifecycleCommands.Complete command) {
        AiInvocation invocation = requireRunningAttempt(command.sourceAppId(), command.tenantId(), command.invocationId(), command.expectedAttemptNo());
        Instant now = clock.instant();
        AiStoredPayload responsePayload = payloadCodec.encode(
                payloadContext(invocation, AiInvocationPayloadContext.Purpose.RESPONSE),
                command.responsePayload()
        );
        AiInvocation completed = invocation.completed(
                responsePayload,
                null,
                command.resultSummaryPayload(),
                command.providerRequestId(),
                now.plus(retentionPolicy.governedResponseRetention()),
                now
        );
        if (!repository.updateIfVersionMatches(completed, versionNo(invocation))) {
            throw new IllegalStateException("AI invocation completion lost persistence race");
        }
        finishAttempt(invocation, AiInvocationAttemptStatus.SUCCEEDED, command.providerRequestId(), null,
                command.resultSummaryPayload(), now);
    }

    @Transactional
    public void permanentFailure(AiInvocationLifecycleCommands.Fail command) {
        finishFailedAttempt(command, AiInvocationAttemptStatus.FAILED);
    }

    @Transactional
    public void ownedOutcomeUnknown(AiInvocationLifecycleCommands.Fail command) {
        finishFailedAttempt(command, AiInvocationAttemptStatus.OUTCOME_UNKNOWN);
    }

    private void finishFailedAttempt(AiInvocationLifecycleCommands.Fail command, AiInvocationAttemptStatus status) {
        AiInvocation invocation = requireRunningAttempt(command.sourceAppId(), command.tenantId(), command.invocationId(), command.expectedAttemptNo());
        Instant now = clock.instant();
        AiInvocation failed = withTerminalRetention(invocation.failed(command.safeErrorCode(), command.resultSummaryPayload(), now), now);
        if (!repository.updateIfVersionMatches(failed, versionNo(invocation))) {
            throw new IllegalStateException("AI invocation failure lost persistence race");
        }
        finishAttempt(invocation, status, null, command.safeErrorCode(),
                command.resultSummaryPayload(), now);
    }

    private AiInvocation withTerminalRetention(AiInvocation invocation, Instant now) {
        return invocation.withRetentionExpiresAt(now.plus(retentionPolicy.governedResponseRetention()), now);
    }

    private void finishAttempt(AiInvocation invocation, AiInvocationAttemptStatus status, String providerRequestId,
            String safeErrorCode, String summaryPayload, Instant finishedAt) {
        debugRepository.finishAttempt(invocation.sourceAppId(), invocation.tenantId(), invocation.id(),
                invocation.attemptCount(), status, providerRequestId, safeErrorCode, summaryPayload, finishedAt);
    }

    private AiInvocation requireRunningAttempt(Long sourceAppId, Long tenantId, Long invocationId, int expectedAttemptNo) {
        AiInvocation invocation = load(sourceAppId, tenantId, invocationId);
        if (invocation.status() != AiInvocationStatus.RUNNING || invocation.attemptCount() != expectedAttemptNo) {
            throw new IllegalStateException("AI invocation attempt is no longer current");
        }
        return invocation;
    }

    private AiInvocation load(Long sourceAppId, Long tenantId, Long invocationId) {
        return repository.findByIdForUpdate(sourceAppId, tenantId, invocationId)
                .orElseThrow(() -> new IllegalArgumentException("AI invocation not found"));
    }

    private static AiInvocationPayloadContext payloadContext(
            AiInvocation invocation,
            AiInvocationPayloadContext.Purpose purpose
    ) {
        return new AiInvocationPayloadContext(
                invocation.sourceAppId(),
                invocation.tenantId(),
                invocation.id(),
                invocation.invocationType(),
                purpose
        );
    }

    private static long versionNo(AiInvocation invocation) {
        return invocation.versionNo();
    }
}
