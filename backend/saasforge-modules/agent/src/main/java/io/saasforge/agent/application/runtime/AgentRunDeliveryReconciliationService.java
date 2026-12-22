package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusView;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;

import java.time.Clock;
import java.util.Objects;

public final class AgentRunDeliveryReconciliationService {

    private static final String AGENT_RUN_TIMEOUT = "AGENT_RUN_TIMEOUT";
    private static final String AGENT_DELIVERY_EXHAUSTED = "AGENT_DELIVERY_EXHAUSTED";
    private static final String AGENT_ASYNC_DELIVERY_INCONSISTENT =
            "AGENT_ASYNC_DELIVERY_INCONSISTENT";
    private static final String AGENT_ASYNC_JOB_MISSING = "AGENT_ASYNC_JOB_MISSING";
    private static final String AGENT_ASYNC_JOB_SCOPE_MISMATCH = "AGENT_ASYNC_JOB_SCOPE_MISMATCH";
    private static final String AGENT_RUN_CANCELLED = "AGENT_RUN_CANCELLED";

    private final AgentRunRepository runs;
    private final AgentAsyncJobStatusPort jobs;
    private final AgentRunHostService coordinator;
    private final Clock clock;
    private final io.saasforge.asynctask.core.AsyncJobControlService jobControl;

    public AgentRunDeliveryReconciliationService(
            AgentRunRepository runs,
            AgentAsyncJobStatusPort jobs,
            AgentRunHostService coordinator,
            Clock clock,
            io.saasforge.asynctask.core.AsyncJobControlService jobControl) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.jobControl = Objects.requireNonNull(jobControl);
    }

    public void reconcile(AgentRuntimeScope scope, Long runId) {
        AgentRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        Long requiredRunId = AgentContracts.requirePositiveId(runId, "runId");
        AgentRun run = runs.findById(requiredScope, requiredRunId).orElse(null);
        if (run == null) {
            return;
        }
        AgentAsyncJobStatusView job =
                jobs.find(requiredScope.tenantId(), run.asyncJobId()).orElse(null);
        if (isTerminal(run.status())) {
            if (run.status() != AgentRunStatus.SUCCEEDED && job != null && correlates(run, job))
                cancelActiveJob(job);
            return;
        }
        if (job == null) {
            fail(requiredScope, requiredRunId, AGENT_ASYNC_JOB_MISSING);
            return;
        }
        if (!correlates(run, job)) {
            fail(requiredScope, requiredRunId, AGENT_ASYNC_JOB_SCOPE_MISMATCH);
            return;
        }
        if (run.status() == AgentRunStatus.CANCEL_REQUESTED) {
            coordinator.cancel(requiredScope, requiredRunId, AGENT_RUN_CANCELLED);
            cancelActiveJob(job);
            return;
        }
        if (!clock.instant().isBefore(run.deadlineAt())) {
            expire(requiredScope, requiredRunId);
            return;
        }
        if (job.status() == AsyncJobStatus.TIMEOUT) {
            if (job.timeoutAt() != null && job.timeoutAt().isAfter(clock.instant())) {
                fail(requiredScope, requiredRunId, AGENT_ASYNC_DELIVERY_INCONSISTENT);
                return;
            }
            expire(requiredScope, requiredRunId);
            return;
        }
        if (job.status() == AsyncJobStatus.FAILED) {
            fail(requiredScope, requiredRunId, AGENT_DELIVERY_EXHAUSTED);
            return;
        }
        if (job.status() == AsyncJobStatus.CANCELLED) {
            coordinator.cancel(requiredScope, requiredRunId, AGENT_RUN_CANCELLED);
            return;
        }
        if (job.status() == AsyncJobStatus.SUCCEEDED) {
            fail(requiredScope, requiredRunId, AGENT_ASYNC_DELIVERY_INCONSISTENT);
        }
    }

    private void cancelActiveJob(AgentAsyncJobStatusView job) {
        if (job.status() == AsyncJobStatus.PENDING
                || job.status() == AsyncJobStatus.RUNNING
                || job.status() == AsyncJobStatus.WAITING_INPUT
                || job.status() == AsyncJobStatus.WAITING_RETRY
                || job.status() == AsyncJobStatus.WAITING_CALLBACK)
            jobControl.cancel(job.tenantId(), job.sourceAppId(), job.asyncJobId());
    }

    private boolean correlates(AgentRun run, AgentAsyncJobStatusView job) {
        return job.tenantId().equals(run.scope().tenantId())
                && job.sourceAppId().equals(run.scope().sourceAppId())
                && job.asyncJobId().equals(run.asyncJobId())
                && AgentRunJobConstants.JOB_TYPE.equals(job.jobType())
                && AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())
                && run.id().toString().equals(job.bizId());
    }

    private void expire(AgentRuntimeScope scope, Long runId) {
        coordinator.expire(scope, runId, AGENT_RUN_TIMEOUT);
    }

    private void fail(AgentRuntimeScope scope, Long runId, String safeCode) {
        coordinator.fail(scope, runId, safeCode);
    }

    private static boolean isTerminal(AgentRunStatus status) {
        return status == AgentRunStatus.SUCCEEDED
                || status == AgentRunStatus.FAILED
                || status == AgentRunStatus.CANCELLED
                || status == AgentRunStatus.EXPIRED;
    }
}
