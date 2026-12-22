package io.saasforge.agent.application.runtime;


import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

class AgentRunWakeupReconcilerTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);

    @Test
    void reconcileBatchUsesCandidateScopeOnlyAsLocatorAndDelegatesExactResume() {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        AgentRunResumeCoordinator coordinator = mock(AgentRunResumeCoordinator.class);
        when(runs.listApprovalResumeCandidates(100L, 2))
                .thenReturn(
                        List.of(
                                new AgentRunWakeCandidate(SCOPE, 101L, 7001L, 3L),
                                new AgentRunWakeCandidate(SCOPE, 105L, 7005L, 3L)));
        AgentRunWakeupReconciler reconciler = new AgentRunWakeupReconciler(runs, coordinator);

        int count = reconciler.reconcileBatch(100L, 2);

        assertThat(count).isEqualTo(2);
        assertThat(reconciler.lastScannedRunId()).isEqualTo(105L);
        verify(coordinator).resumeIfReady(SCOPE, 101L, 7001L);
        verify(coordinator).resumeIfReady(SCOPE, 105L, 7005L);
    }

    @Test
    void contributesBoundedCursorPassesToSharedAsyncJobScheduler() {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        AgentRunResumeCoordinator coordinator = mock(AgentRunResumeCoordinator.class);
        var first = new AgentRunWakeCandidate(SCOPE, 101L, 7001L, 3L);
        when(runs.listApprovalResumeCandidates(0L, 1)).thenReturn(List.of(first));
        when(runs.listApprovalResumeCandidates(101L, 1)).thenReturn(List.of());
        AgentRunWakeupReconciler reconciler = new AgentRunWakeupReconciler(runs, coordinator);

        assertThat(reconciler).isInstanceOf(AsyncJobReconciliationContributor.class);
        ((AsyncJobReconciliationContributor) reconciler).reconcile(1);
        ((AsyncJobReconciliationContributor) reconciler).reconcile(1);

        verify(runs).listApprovalResumeCandidates(0L, 1);
        verify(runs).listApprovalResumeCandidates(101L, 1);
        assertThat(reconciler.lastScannedRunId()).isZero();
    }

    @Test
    void deliveryReconcilerDelegatesEachCandidateToService() {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        AgentRunDeliveryReconciliationService service =
                mock(AgentRunDeliveryReconciliationService.class);
        when(runs.listDeliveryReconciliationCandidates(0L, 1))
                .thenReturn(
                        List.of(
                                new AgentRunDeliveryCandidate(
                                        SCOPE,
                                        101L,
                                        7001L,
                                        3L,
                                        java.time.Instant.parse("2026-08-26T11:05:00Z"))));
        AgentRunDeliveryReconciler reconciler = new AgentRunDeliveryReconciler(runs, service);

        int count = reconciler.reconcileBatch(0L, 1);

        assertThat(count).isEqualTo(1);
        assertThat(reconciler.lastScannedRunId()).isEqualTo(101L);
        verify(service).reconcile(SCOPE, 101L);
    }

    @SuppressWarnings("unused")
    private static final class UnusedRepositoryMethods implements AgentRunRepository {
        @Override
        public void insert(AgentRun run) {}

        @Override
        public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
            return Optional.empty();
        }

        @Override
        public List<AgentRunWakeCandidate> listApprovalResumeCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public Optional<AgentRun> findByThreadAndIdempotencyKey(
                AgentRuntimeScope scope, Long threadId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId) {
            return Optional.empty();
        }

        @Override
        public List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query) {
            return List.of();
        }

        @Override
        public boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean approvalResumeReady(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_APPROVAL_WAKE_QUERY_UNAVAILABLE");
            }

        @Override
        public boolean existsByRelease(io.saasforge.metadata.MetadataOwner releaseScope, Long releaseId) {
                return false;
            }
    }
}
