package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStagedReleaseCandidate;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded database-only cleanup pass driven by the generic AsyncJob scheduler. */
public final class AgentStagedReleaseCleanupReconciler implements AsyncJobReconciliationContributor {

    private static final Cursor INITIAL_CURSOR = new Cursor(Instant.EPOCH, 0L);

    private final AgentReleaseRepository releases;
    private final AgentDraftRepository drafts;
    private final AgentRunRepository runs;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final Duration retention;
    private final AtomicReference<Cursor> cursor = new AtomicReference<>(INITIAL_CURSOR);

    public AgentStagedReleaseCleanupReconciler(
            AgentReleaseRepository releases,
            AgentDraftRepository drafts,
            AgentRunRepository runs,
            TransactionOperations transactions,
            Clock clock,
            Duration retention
    ) {
        this.releases = Objects.requireNonNull(releases, "releases must not be null");
        this.drafts = Objects.requireNonNull(drafts, "drafts must not be null");
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.retention = Objects.requireNonNull(retention, "retention must not be null");
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("retention must be positive");
        }
    }

    @Override
    public void reconcile(int limit) {
        if (limit <= 0) {
            return;
        }
        Cursor current = cursor.get();
        reconcileBatch(current.createdAt(), current.releaseId(), limit);
    }

    public int reconcileBatch(Instant afterCreatedAt, long afterReleaseIdExclusive, int limit) {
        Objects.requireNonNull(afterCreatedAt, "afterCreatedAt must not be null");
        if (afterReleaseIdExclusive < 0L) {
            throw new IllegalArgumentException("afterReleaseIdExclusive must not be negative");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<AgentStagedReleaseCandidate> candidates = releases.listStagedBefore(
                clock.instant().minus(retention), afterCreatedAt, afterReleaseIdExclusive, limit
        );
        for (AgentStagedReleaseCandidate candidate : candidates) {
            transactions.executeWithoutResult(status -> abandonIfUnused(candidate));
            cursor.set(new Cursor(candidate.createdAt(), candidate.releaseId()));
        }
        if (candidates.isEmpty()) {
            cursor.set(INITIAL_CURSOR);
        }
        return candidates.size();
    }

    private void abandonIfUnused(AgentStagedReleaseCandidate candidate) {
        AgentRelease release = releases.findByIdForUpdate(candidate.scope(), candidate.releaseId()).orElse(null);
        if (release == null || release.status() != AgentReleaseStatus.STAGED) {
            return;
        }
        if (drafts.existsByMaterializedReleaseId(release.scope(), release.id())
                || runs.existsByRelease(release.scope(), release.id())
                || releases.hasActiveReferences(release.scope(), release.id())) {
            return;
        }
        AgentRelease abandoned = release.abandon(
                PrincipalType.SYSTEM,
                null,
                clock.instant(),
                "agent-staged-release-cleanup:" + release.id()
        );
        releases.updateStatusIfVersionMatches(abandoned, release.versionNo());
    }

    public Instant lastScannedCreatedAt() {
        return cursor.get().createdAt();
    }

    public long lastScannedReleaseId() {
        return cursor.get().releaseId();
    }

    private record Cursor(Instant createdAt, long releaseId) {
    }
}
