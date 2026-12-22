package io.saasforge.agent.application.runtime;

import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

public final class AgentRunWakeupReconciler implements AsyncJobReconciliationContributor {

    private final AgentRunRepository runs;
    private final AgentRunResumeCoordinator resumeCoordinator;
    private final AtomicLong lastScannedRunId = new AtomicLong();

    public AgentRunWakeupReconciler(
            AgentRunRepository runs,
            AgentRunResumeCoordinator resumeCoordinator
    ) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.resumeCoordinator = Objects.requireNonNull(resumeCoordinator, "resumeCoordinator must not be null");
    }

    public int reconcileBatch(long afterRunIdExclusive, int limit) {
        if (afterRunIdExclusive < 0) {
            throw new IllegalArgumentException("afterRunIdExclusive must not be negative");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<AgentRunWakeCandidate> candidates = runs.listApprovalResumeCandidates(afterRunIdExclusive, limit);
        for (AgentRunWakeCandidate candidate : candidates) {
            resumeCoordinator.resumeIfReady(candidate.scope(), candidate.runId(), candidate.asyncJobId());
            lastScannedRunId.accumulateAndGet(candidate.runId(), Math::max);
        }
        if (candidates.isEmpty()) {
            lastScannedRunId.set(0L);
        }
        return candidates.size();
    }

    @Override
    public void reconcile(int limit) {
        if (limit <= 0) {
            return;
        }
        reconcileBatch(lastScannedRunId.get(), limit);
    }

    public long lastScannedRunId() {
        return lastScannedRunId.get();
    }
}
