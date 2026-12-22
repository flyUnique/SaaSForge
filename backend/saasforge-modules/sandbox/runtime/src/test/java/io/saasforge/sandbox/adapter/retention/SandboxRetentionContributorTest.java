package io.saasforge.sandbox.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-07-25T10:00:00Z");

    private final RecordingStore store = new RecordingStore();
    private final SandboxRetentionContributor contributor = new SandboxRetentionContributor(store);

    @Test
    void exposesDeletePolicyAndReturnsStableCursor() {
        store.candidates = List.of(
                new SandboxRetentionContributor.Candidate(101L, CUTOFF.minusSeconds(2)),
                new SandboxRetentionContributor.Candidate(102L, CUTOFF.minusSeconds(1)));

        RetentionCandidateBatch batch = contributor.findCandidates(context(false), null, 2);

        assertThat(contributor.targetCode()).isEqualTo("sandbox-instance");
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
        assertThat(batch.candidates()).extracting(candidate -> candidate.resourceId()).containsExactly(101L, 102L);
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(CUTOFF.minusSeconds(1), 102L));
        assertThat(batch.hasMore()).isTrue();
        assertThat(store.tenantId).isEqualTo(10L);
        assertThat(store.cutoff).isEqualTo(CUTOFF);
    }

    @Test
    void dryRunDoesNotDeleteAndApplyDeletesThroughStore() {
        RetentionMutationResult dryRun = contributor.apply(context(true), RetentionAction.DELETE, List.of(101L, 102L));
        RetentionMutationResult deleted = contributor.apply(context(false), RetentionAction.DELETE, List.of(101L, 102L));

        assertThat(dryRun.deletedCount()).isZero();
        assertThat(deleted.deletedCount()).isEqualTo(2L);
        assertThat(store.deletedIds).containsExactly(101L, 102L);
    }

    private static RetentionCleanupContext context(boolean dryRun) {
        return new RetentionCleanupContext(10L,
                1L,
                9001L,
                NOW,
                CUTOFF,
                dryRun,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private static final class RecordingStore implements SandboxRetentionContributor.Store {
        private List<SandboxRetentionContributor.Candidate> candidates = List.of();
        private Long tenantId;
        private Instant cutoff;
        private List<Long> deletedIds = new ArrayList<>();

        @Override
        public List<SandboxRetentionContributor.Candidate> findTerminalCandidates(
                Long tenantId,
                Long sourceAppId,
                Instant cutoff,
                RetentionCursor cursor,
                int limit
        ) {
            this.tenantId = tenantId;
            this.cutoff = cutoff;
            return candidates.stream().limit(limit).toList();
        }

        @Override
        public long deleteTerminal(Long tenantId, Long sourceAppId, Instant cutoff, List<Long> resourceIds) {
            this.tenantId = tenantId;
            this.cutoff = cutoff;
            deletedIds = List.copyOf(resourceIds);
            return resourceIds.size();
        }
    }
}
