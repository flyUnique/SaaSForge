package io.saasforge.agent.application.approval;

import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded database-only approval expiry pass driven by the generic AsyncJob scheduler. */
public final class AgentApprovalExpiryReconciler implements AsyncJobReconciliationContributor {

    private static final Cursor INITIAL_CURSOR = new Cursor(Instant.EPOCH, 0L);

    private final AgentApprovalRepository approvals;
    private final AgentApprovalExpiryService expiryService;
    private final Clock clock;
    private final AtomicReference<Cursor> cursor = new AtomicReference<>(INITIAL_CURSOR);

    public AgentApprovalExpiryReconciler(
            AgentApprovalRepository approvals,
            AgentApprovalExpiryService expiryService,
            Clock clock
    ) {
        this.approvals = Objects.requireNonNull(approvals, "approvals must not be null");
        this.expiryService = Objects.requireNonNull(expiryService, "expiryService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void reconcile(int limit) {
        if (limit <= 0) {
            return;
        }
        Cursor current = cursor.get();
        reconcileBatch(current.expiresAt(), current.approvalId(), limit);
    }

    public int reconcileBatch(Instant afterExpiresAt, long afterApprovalIdExclusive, int limit) {
        Instant requiredAfterExpiresAt = Objects.requireNonNull(
                afterExpiresAt,
                "afterExpiresAt must not be null"
        );
        if (afterApprovalIdExclusive < 0) {
            throw new IllegalArgumentException("afterApprovalIdExclusive must not be negative");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<AgentApprovalExpiryCandidate> candidates = approvals.listDueCandidates(
                clock.instant(),
                requiredAfterExpiresAt,
                afterApprovalIdExclusive,
                limit
        );
        for (AgentApprovalExpiryCandidate candidate : candidates) {
            expiryService.expire(candidate);
            cursor.set(new Cursor(candidate.expiresAt(), candidate.approvalId()));
        }
        if (candidates.isEmpty()) {
            cursor.set(INITIAL_CURSOR);
        }
        return candidates.size();
    }

    public long lastScannedApprovalId() {
        return cursor.get().approvalId();
    }

    public Instant lastScannedExpiresAt() {
        return cursor.get().expiresAt();
    }

    private record Cursor(Instant expiresAt, long approvalId) {
    }
}
