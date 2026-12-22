package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobNotFoundException;
import io.saasforge.asynctask.core.AsyncJobStateConflictException;
import io.saasforge.asynctask.core.AsyncJobStatus;

import java.time.Clock;
import java.util.Objects;

public final class AgentRunResumeCoordinator {

    private static final String AGENT_RUN_TIMEOUT = "AGENT_RUN_TIMEOUT";

    private final AgentRunRepository runs;
    private final AsyncJobControlService jobControl;
    private final AgentRunHostService stateCoordinator;
    private final Clock clock;
    private final io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort jobs;

    public AgentRunResumeCoordinator(
            AgentRunRepository runs,
            AsyncJobControlService jobControl,
            AgentRunHostService stateCoordinator,
            Clock clock,
            io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort jobs) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.jobControl = Objects.requireNonNull(jobControl, "jobControl must not be null");
        this.stateCoordinator =
                Objects.requireNonNull(stateCoordinator, "stateCoordinator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.jobs = Objects.requireNonNull(jobs);
    }

    public AgentRunResumeResult resumeIfReady(
            AgentRuntimeScope scope, Long runId, Long asyncJobId) {
        AgentRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        Long requiredRunId = AgentContracts.requirePositiveId(runId, "runId");
        Long requiredAsyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        AgentRun run = runs.findById(requiredScope, requiredRunId).orElse(null);
        if (run == null
                || !run.asyncJobId().equals(requiredAsyncJobId)
                || isTerminal(run.status())) {
            return AgentRunResumeResult.STALE_OR_TERMINAL;
        }
        var job = jobs.find(requiredScope.tenantId(), requiredAsyncJobId).orElse(null);
        if (job == null
                || !requiredScope.tenantId().equals(job.tenantId())
                || !requiredScope.sourceAppId().equals(job.sourceAppId())
                || !requiredAsyncJobId.equals(job.asyncJobId())
                || !io.saasforge.agent.core.run.AgentRunJobConstants.JOB_TYPE.equals(job.jobType())
                || !io.saasforge.agent.core.run.AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())
                || !requiredRunId.toString().equals(job.bizId()))
            return AgentRunResumeResult.STALE_OR_TERMINAL;
        if (!clock.instant().isBefore(run.deadlineAt())) {
            expireRunAndInputJob(requiredScope, requiredRunId, requiredAsyncJobId);
            return AgentRunResumeResult.STALE_OR_TERMINAL;
        }
        if (run.status() != AgentRunStatus.WAITING_APPROVAL) {
            return AgentRunResumeResult.RUN_NOT_READY;
        }
        if (!runs.approvalResumeReady(requiredScope, requiredRunId)) {
            return AgentRunResumeResult.RUN_NOT_READY;
        }
        try {
            if (!jobControl.isWaitingInput(requiredScope.tenantId(), requiredScope.sourceAppId(), requiredAsyncJobId)) {
                return AgentRunResumeResult.JOB_NOT_WAITING;
            }
            AsyncJob resumed =
                    jobControl.resumeWaitingInput(requiredScope.tenantId(), requiredScope.sourceAppId(), requiredAsyncJobId);
            if (resumed.status() == AsyncJobStatus.PENDING
                    || resumed.status() == AsyncJobStatus.RUNNING) {
                return AgentRunResumeResult.RESUMED;
            }
            return AgentRunResumeResult.STALE_OR_TERMINAL;
        } catch (AsyncJobNotFoundException exception) {
            return AgentRunResumeResult.STALE_OR_TERMINAL;
        } catch (AsyncJobStateConflictException | IllegalStateException exception) {
            return AgentRunResumeResult.JOB_NOT_WAITING;
        }
    }

    private void expireRunAndInputJob(AgentRuntimeScope scope, Long runId, Long asyncJobId) {
        try {
            stateCoordinator.expire(scope, runId, AGENT_RUN_TIMEOUT);
        } catch (RuntimeException ignored) {
            // Reconciliation is idempotent; delivery reconciliation will converge any race.
        }
        try {
            jobControl.timeoutWaitingInput(scope.tenantId(), scope.sourceAppId(), asyncJobId, AGENT_RUN_TIMEOUT);
        } catch (RuntimeException ignored) {
            // A concurrent sweeper or cancel may have won; leave it for delivery reconciliation.
        }
    }

    private static boolean isTerminal(AgentRunStatus status) {
        return status == AgentRunStatus.SUCCEEDED
                || status == AgentRunStatus.FAILED
                || status == AgentRunStatus.CANCELLED
                || status == AgentRunStatus.EXPIRED;
    }
}
