package io.saasforge.agent.application.runtime;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.telemetry.AgentRunTelemetry;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.port.execution.AgentExecutionCommand;
import io.saasforge.agent.port.execution.AgentExecutionResult;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Outer execution lifecycle only: identity, job admission, lease and terminal facts. */
public final class AgentRunHostService {
    public static final Duration LEASE_TTL = Duration.ofSeconds(30);

    public record Admission(AgentScopeInvocation invocation, AgentExecutionResult outcome) {
        public Admission {
            if ((invocation == null) == (outcome == null))
                throw new IllegalArgumentException("AGENT_ADMISSION_INVALID");
        }
    }

    private final AgentRunRepository runs;
    private final AgentRunResultRepository results;
    private final AgentSessionLeaseRepository leases;
    private final AgentAsyncJobStatusPort jobs;
    private final AgentCurrentSecurityContextResolver identities;
    private final AgentRunStepRepository steps;
    private final AgentToolCallRepository tools;
    private final AgentApprovalRepository approvals;
    private final AgentBudgetRepository budgets;
    private final AgentRunEventRepository events;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AgentRunTelemetry telemetry;

    public AgentRunHostService(
            AgentRunRepository runs,
            AgentRunResultRepository results,
            AgentSessionLeaseRepository leases,
            AgentAsyncJobStatusPort jobs,
            AgentCurrentSecurityContextResolver identities,
            AgentRunStepRepository steps,
            AgentToolCallRepository tools,
            AgentApprovalRepository approvals,
            AgentBudgetRepository budgets,
            AgentRunEventRepository events,
            Supplier<Long> ids,
            Clock clock,
            AgentRunTelemetry telemetry) {
        this.telemetry = java.util.Objects.requireNonNull(telemetry);
        this.runs = runs;
        this.results = results;
        this.leases = leases;
        this.jobs = jobs;
        this.identities = identities;
        this.steps = steps;
        this.tools = tools;
        this.approvals = approvals;
        this.budgets = budgets;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
    }

    public Admission admit(AgentExecutionCommand command) {
        Objects.requireNonNull(command);
        var run = runs.findById(command.scope(), command.runId()).orElse(null);
        if (run == null) return rejected(command, "AGENT_RUN_NOT_FOUND");
        var job = jobs.find(command.scope().tenantId(), command.asyncJobId()).orElse(null);
        if (!run.asyncJobId().equals(command.asyncJobId())
                || job == null
                || !job.tenantId().equals(run.scope().tenantId())
                || !job.sourceAppId().equals(run.scope().sourceAppId())
                || !job.asyncJobId().equals(run.asyncJobId())
                || !AgentRunJobConstants.JOB_TYPE.equals(job.jobType())
                || !AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())
                || !run.id().toString().equals(job.bizId()))
            return rejected(command, "AGENT_RUN_JOB_SCOPE_MISMATCH");
        if (terminal(run.status())) return new Admission(null, outcome(run));
        if (run.status() == AgentRunStatus.CANCEL_REQUESTED
                || job.status() == AsyncJobStatus.CANCELLED)
            return new Admission(
                    null, outcome(cancel(run.scope(), run.id(), "AGENT_RUN_CANCELLED")));
        if (!run.deadlineAt().isAfter(clock.instant()) || job.status() == AsyncJobStatus.TIMEOUT)
            return new Admission(null, outcome(expire(run.scope(), run.id(), "AGENT_RUN_TIMEOUT")));
        if (job.status() != AsyncJobStatus.RUNNING)
            return rejected(command, "AGENT_ASYNC_JOB_NOT_RUNNING");
        var key = key(run);
        String block = continuationBlockCode(leases, key);
        if (block != null) {
            return new Admission(null, outcome(fail(run.scope(), run.id(), block)));
        }
        io.saasforge.security.SecurityContext current;
        try {
            current = identities.resolve(run.identitySnapshot());
        } catch (AgentIdentityUnavailableException | SecurityException denied) {
            return new Admission(
                    null, outcome(fail(run.scope(), run.id(), "AGENT_IDENTITY_UNAVAILABLE")));
        }
        var lease = leases.claim(key, run.id(), run.asyncJobId(), LEASE_TTL).orElse(null);
        if (lease == null)
            return new Admission(
                    null,
                    new AgentExecutionResult.RetryableFailure(run.id(), "AGENT_SESSION_BUSY"));
        try {
            var admission =
                    leases.withActiveLease(
                            lease,
                            () -> {
                                var persisted =
                                        runs.findByIdForUpdate(run.scope(), run.id()).orElseThrow();
                                if (terminal(persisted.status()))
                                    return new Admission(null, outcome(persisted));
                                var invocation =
                                        new AgentScopeInvocation(persisted, lease, current, command.deliveryAttempt());
                                invocation.requireCurrentIdentity(
                                        identities.resolve(persisted.identitySnapshot()));
                                return new Admission(invocation, null);
                            });
            if (admission.outcome() != null) leases.release(lease);
            return admission;
        } catch (RuntimeException failure) {
            leases.release(lease);
            throw failure;
        }
    }

    public AgentScopeInvocation start(AgentScopeInvocation invocation) {
        return leases.withActiveLease(
                invocation.lease(),
                () -> {
                    var run =
                            runs.findByIdForUpdate(invocation.run().scope(), invocation.run().id())
                                    .orElseThrow();
                    invocation.requireCurrentIdentity(identities.resolve(run.identitySnapshot()));
                    if (leases.directoryBlocked(invocation.lease())) {
                        throw new AgentRuntimePolicyException("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
                    }
                    if (!run.deadlineAt().isAfter(clock.instant()))
                        throw new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT");
                    var next =
                            switch (run.status()) {
                                case QUEUED -> run.start(clock.instant());
                                case WAITING_APPROVAL -> run.resumeAfterApproval(clock.instant());
                                case RUNNING -> run;
                                default ->
                                        throw new AgentRuntimePolicyException(
                                                "AGENT_RUN_NOT_ACTIVE");
                            };
                    if (next != run)
                        next =
                                persist(
                                        run,
                                        next,
                                        run.status() == AgentRunStatus.QUEUED
                                                ? "RUN_STARTED"
                                                : "RUN_RESUMED",
                                        "AGENT_RUN_STARTED");
                    return new AgentScopeInvocation(
                            next, invocation.lease(), invocation.securityContext(), invocation.deliveryAttempt());
                });
    }

    /** The durable native pause is the prerequisite for exposing WAITING_APPROVAL. */
    public AgentRun waitForApproval(
            AgentScopeInvocation invocation,
            io.saasforge.agent.port.runtime.AgentTurnSuspensionRepository suspensions) {
        return suspensions.withSuspended(
                invocation,
                suspension -> {
                    var run =
                            runs.findByIdForUpdate(invocation.run().scope(), invocation.run().id())
                                    .orElseThrow();
                    invocation.requireCurrentIdentity(identities.resolve(run.identitySnapshot()));
                    if (leases.directoryBlocked(invocation.lease())) {
                        throw new AgentRuntimePolicyException("AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE");
                    }
                    if (!run.deadlineAt().isAfter(clock.instant()))
                        throw new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT");
                    if (run.status() == AgentRunStatus.WAITING_APPROVAL) return run;
                    if (run.status() != AgentRunStatus.RUNNING)
                        throw new AgentRuntimePolicyException("AGENT_RUN_NOT_ACTIVE");
                    return persist(
                            run,
                            run.waitForApproval(clock.instant()),
                            "RUN_WAITING_APPROVAL",
                            "AGENT_APPROVAL_REQUIRED");
                });
    }

    public AgentRun failOwned(AgentScopeInvocation invocation, String safeCode) {
        return leases.withSessionLock(
                invocation.lease().key(),
                () -> {
                    if (!leases.isInvalidated(invocation.lease().key()))
                        leases.requireActive(invocation.lease());
                    return terminalLocked(
                            invocation.run().scope(),
                            invocation.run().id(),
                            AgentRunStatus.FAILED,
                            safeCode);
                });
    }

    /**
     * Caller owns the short Run transaction. No root lock is taken while another entry holds Run.
     */
    public AgentRunCancellationResult requestCancellation(AgentRuntimeScope scope, Long runId) {
        return requestCancellation(scope, runId, null);
    }

    public AgentRunCancellationResult requestCancellation(
            AgentRuntimeScope scope, Long runId, io.saasforge.security.SecurityContext actor) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive())
            throw new IllegalStateException("AGENT_CONTROL_TRANSACTION_REQUIRED");
        var run = runs.findByIdForUpdate(scope, runId).orElseThrow();
        if (terminal(run.status()) || run.status() == AgentRunStatus.CANCEL_REQUESTED)
            return new AgentRunCancellationResult(run, false);
        var next =
                persist(
                        run,
                        run.requestCancel(clock.instant()),
                        "RUN_CANCEL_REQUESTED",
                        "AGENT_RUN_CANCEL_REQUESTED",
                        actor);
        return new AgentRunCancellationResult(next, true);
    }

    public AgentRun cancel(AgentRuntimeScope scope, Long runId, String safeCode) {
        return terminate(scope, runId, AgentRunStatus.CANCELLED, safeCode);
    }

    public AgentRun fail(AgentRuntimeScope scope, Long runId, String safeCode) {
        return terminate(scope, runId, AgentRunStatus.FAILED, safeCode);
    }

    public AgentRun expire(AgentRuntimeScope scope, Long runId, String safeCode) {
        return terminate(scope, runId, AgentRunStatus.EXPIRED, safeCode);
    }

    private AgentRun terminate(
            AgentRuntimeScope scope, Long runId, AgentRunStatus target, String code) {
        var locator = runs.findById(scope, runId).orElseThrow();
        return leases.withSessionLock(
                key(locator), () -> terminalLocked(scope, runId, target, code));
    }

    private AgentRun terminalLocked(
            AgentRuntimeScope scope, Long runId, AgentRunStatus target, String code) {
        var run = runs.findByIdForUpdate(scope, runId).orElseThrow();
        if (terminal(run.status())) return run;
        var now = clock.instant();
        var next =
                switch (target) {
                    case CANCELLED -> run.cancel(null, code, now);
                    case EXPIRED -> run.expire(code, now);
                    case FAILED -> run.fail(code, now);
                    default -> throw new IllegalArgumentException("AGENT_TERMINAL_STATUS_INVALID");
                };
        steps.cancelAllActiveForRun(scope, runId, now);
        tools.terminalizeAllActiveForRun(scope, runId, now, code);
        approvals.cancelAllPendingForRun(scope, runId, now);
        budgets.releaseAllReservedForRun(scope, runId, now);
        var saved = persist(run, next, "RUN_" + target.name(), code);
        if (run.startedAt() != null) leases.blockExecution(key(run), run.id(), code);
        leases.revoke(key(run), run.id());
        return saved;
    }

    private AgentRun persist(AgentRun previous, AgentRun next, String eventType, String code) {
        return persist(previous, next, eventType, code, null);
    }

    private AgentRun persist(
            AgentRun previous,
            AgentRun next,
            String eventType,
            String code,
            io.saasforge.security.SecurityContext actor) {
        var body =
                JsonNodeFactory.instance
                        .objectNode()
                        .put("runId", next.id().toString())
                        .put("status", next.status().name())
                        .put("safeCode", code)
                        .put(
                                "actorType",
                                actor == null ? "SYSTEM" : actor.actor().actorType().name())
                        .put(
                                "actorId",
                                actor == null ? null : actor.actor().actorId().toString())
                        .put("asyncJobId", next.asyncJobId().toString());
        var saved = next.withLastEventSequence(previous.lastEventSequence() + 1);
        events.appendAll(
                List.of(
                        new AgentRunEvent(
                                ids.get(),
                                saved.scope(),
                                saved.id(),
                                saved.lastEventSequence(),
                                eventType,
                                body,
                                clock.instant())));
        if (!runs.updateIfVersionMatches(saved, previous.versionNo()))
            throw new IllegalStateException("AGENT_RUN_STATE_CONFLICT");
        telemetry.transition(saved, eventType, actor);
        return saved;
    }

    public AgentExecutionResult outcome(AgentRun run) {
        String code = run.terminalReasonCode();
        return switch (run.status()) {
            case SUCCEEDED ->
                    results.findByRunId(run.scope(), run.id())
                            .<AgentExecutionResult>map(
                                    result ->
                                            new AgentExecutionResult.Completed(
                                                    run.id(),
                                                    result.finalMessageId(),
                                                    run.lastEventSequence()))
                            .orElseGet(
                                    () ->
                                            new AgentExecutionResult.PermanentFailure(
                                                    run.id(), "AGENT_RESULT_MISSING"));
            case CANCELLED -> new AgentExecutionResult.Cancelled(run.id(), code);
            case EXPIRED -> new AgentExecutionResult.Expired(run.id(), code);
            case FAILED -> new AgentExecutionResult.PermanentFailure(run.id(), code);
            case WAITING_APPROVAL ->
                    new AgentExecutionResult.Waiting(
                            run.id(),
                            run.status(),
                            "AGENT_APPROVAL_REQUIRED",
                            approvals.findPendingByRunId(run.scope(), run.id()).stream()
                                    .findFirst()
                                    .map(a -> a.id())
                                    .orElse(null));
            default ->
                    new AgentExecutionResult.RetryableFailure(run.id(), "AGENT_RUN_NOT_TERMINAL");
        };
    }

    private static Admission rejected(AgentExecutionCommand c, String code) {
        return new Admission(null, new AgentExecutionResult.PermanentFailure(c.runId(), code));
    }

    public static String continuationBlockCode(AgentSessionLeaseRepository leases, AgentSessionKey key) {
        boolean blocked = leases.isExecutionBlocked(key);
        // Admission may lock directory rows. Never substitute the read-only conversation projection.
        boolean unavailable = !blocked && (leases.isInvalidated(key) || leases.isDirectoryUnavailable(key));
        return continuationBlockCode(blocked, unavailable);
    }

    public static String continuationBlockCode(boolean executionBlocked, boolean sourceUnavailable) {
        if (executionBlocked) return "AGENT_SESSION_EXECUTION_BLOCKED";
        if (sourceUnavailable) return "AGENT_SESSION_SOURCE_UNAVAILABLE";
        return null;
    }

    public static AgentSessionKey key(AgentRun run) {
        return new AgentSessionKey(
                run.scope(),
                run.identitySnapshot().principalType(),
                run.identitySnapshot().principalId(),
                run.threadId(),
                run.agentReleaseId());
    }

    public static boolean terminal(AgentRunStatus status) {
        return status == AgentRunStatus.SUCCEEDED
                || status == AgentRunStatus.CANCELLED
                || status == AgentRunStatus.FAILED
                || status == AgentRunStatus.EXPIRED;
    }
}
