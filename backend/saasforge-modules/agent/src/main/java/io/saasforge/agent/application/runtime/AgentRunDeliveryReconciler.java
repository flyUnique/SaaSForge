package io.saasforge.agent.application.runtime;

import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

public final class AgentRunDeliveryReconciler implements AsyncJobReconciliationContributor {

    private final AgentRunRepository runs;
    private final AgentRunDeliveryReconciliationService deliveryService;
    private final AtomicLong lastScannedRunId = new AtomicLong();

    public AgentRunDeliveryReconciler(
            AgentRunRepository runs,
            AgentRunDeliveryReconciliationService deliveryService
    ) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.deliveryService = Objects.requireNonNull(deliveryService, "deliveryService must not be null");
    }

    public int reconcileBatch(long afterRunIdExclusive, int limit) {
        if (afterRunIdExclusive < 0) {
            throw new IllegalArgumentException("afterRunIdExclusive must not be negative");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<AgentRunDeliveryCandidate> candidates =
                runs.listDeliveryReconciliationCandidates(afterRunIdExclusive, limit);
        for (AgentRunDeliveryCandidate candidate : candidates) {
            deliveryService.reconcile(candidate.scope(), candidate.runId());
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
