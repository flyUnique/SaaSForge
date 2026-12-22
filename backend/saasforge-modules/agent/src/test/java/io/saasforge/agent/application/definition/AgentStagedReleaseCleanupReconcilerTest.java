package io.saasforge.agent.application.definition;


import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStagedReleaseCandidate;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentStagedReleaseCleanupReconcilerTest {

    private static final Instant NOW = Instant.parse("2026-09-17T12:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);

    @Test
    void abandonsOnlyOldStagedReleasesWithoutDraftOrRunReferences() {
        AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
        AgentDraftRepository drafts = mock(AgentDraftRepository.class);
        AgentRunRepository runs = mock(AgentRunRepository.class);
        Instant createdAt = NOW.minus(Duration.ofDays(2));
        List<AgentStagedReleaseCandidate> candidates = List.of(
                new AgentStagedReleaseCandidate(SCOPE, 101L, createdAt),
                new AgentStagedReleaseCandidate(SCOPE, 102L, createdAt.plusSeconds(1)),
                new AgentStagedReleaseCandidate(SCOPE, 103L, createdAt.plusSeconds(2)),
                new AgentStagedReleaseCandidate(SCOPE, 104L, createdAt.plusSeconds(3))
        );
        when(releases.listStagedBefore(NOW.minus(Duration.ofDays(1)), Instant.EPOCH, 0L, 10))
                .thenReturn(candidates);
        AgentRelease draftReferenced = staged(101L);
        AgentRelease runReferenced = staged(102L);
        AgentRelease unused = staged(103L);
        AgentRelease candidate = staged(104L);
        when(releases.findByIdForUpdate(SCOPE, 104L)).thenReturn(Optional.of(candidate));
        when(releases.hasActiveReferences(SCOPE, 104L)).thenReturn(true);
        AgentRelease abandoned = mock(AgentRelease.class);
        when(releases.findByIdForUpdate(SCOPE, 101L)).thenReturn(Optional.of(draftReferenced));
        when(releases.findByIdForUpdate(SCOPE, 102L)).thenReturn(Optional.of(runReferenced));
        when(releases.findByIdForUpdate(SCOPE, 103L)).thenReturn(Optional.of(unused));
        when(drafts.existsByMaterializedReleaseId(SCOPE, 101L)).thenReturn(true);
        when(runs.existsByRelease(SCOPE, 102L)).thenReturn(true);
        when(unused.abandon(PrincipalType.SYSTEM, null, NOW, "agent-staged-release-cleanup:103"))
                .thenReturn(abandoned);

        AgentStagedReleaseCleanupReconciler reconciler = new AgentStagedReleaseCleanupReconciler(
                releases, drafts, runs, new InlineTransactions(), Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofDays(1)
        );

        assertThat(reconciler.reconcileBatch(Instant.EPOCH, 0L, 10)).isEqualTo(4);
        verify(releases).updateStatusIfVersionMatches(abandoned, 7L);
        verify(draftReferenced, never()).abandon(any(), any(), any(), any());
        verify(runReferenced, never()).abandon(any(), any(), any(), any());
        verify(candidate, never()).abandon(any(), any(), any(), any());
        assertThat(reconciler.lastScannedReleaseId()).isEqualTo(104L);
    }

    private static AgentRelease staged(Long id) {
        AgentRelease release = mock(AgentRelease.class);
        when(release.id()).thenReturn(id);
        when(release.scope()).thenReturn(SCOPE);
        when(release.status()).thenReturn(AgentReleaseStatus.STAGED);
        when(release.versionNo()).thenReturn(7L);
        return release;
    }

    private static final class InlineTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }
}
