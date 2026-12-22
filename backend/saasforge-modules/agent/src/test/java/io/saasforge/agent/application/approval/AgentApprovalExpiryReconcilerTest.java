package io.saasforge.agent.application.approval;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentApprovalExpiryReconcilerTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");

    @Test
    void contributesBoundedKeysetPassesAndResetsCursorAfterExhaustion() {
        AgentApprovalRepository approvals = mock(AgentApprovalRepository.class);
        AgentApprovalExpiryService expiry = mock(AgentApprovalExpiryService.class);
        var first = candidate(101L);
        var second = candidate(105L);
        when(approvals.listDueCandidates(NOW, Instant.EPOCH, 0L, 2)).thenReturn(List.of(first, second));
        when(approvals.listDueCandidates(NOW, NOW, 105L, 2)).thenReturn(List.of());
        AgentApprovalExpiryReconciler reconciler = new AgentApprovalExpiryReconciler(
                approvals,
                expiry,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertThat(reconciler).isInstanceOf(AsyncJobReconciliationContributor.class);
        reconciler.reconcile(2);
        assertThat(reconciler.lastScannedApprovalId()).isEqualTo(105L);
        reconciler.reconcile(2);

        verify(expiry).expire(first);
        verify(expiry).expire(second);
        verify(approvals).listDueCandidates(NOW, NOW, 105L, 2);
        assertThat(reconciler.lastScannedApprovalId()).isZero();
        assertThat(reconciler.lastScannedExpiresAt()).isEqualTo(Instant.EPOCH);
    }

    @Test
    void zeroLimitDoesNoWork() {
        AgentApprovalRepository approvals = mock(AgentApprovalRepository.class);
        AgentApprovalExpiryService expiry = mock(AgentApprovalExpiryService.class);
        AgentApprovalExpiryReconciler reconciler = new AgentApprovalExpiryReconciler(
                approvals,
                expiry,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        reconciler.reconcile(0);

        verifyNoInteractions(approvals, expiry);
    }

    @Test
    void dueTimeAndIdCursorDoesNotStarveAnOlderIdThatExpiresLater() {
        AgentApprovalRepository approvals = mock(AgentApprovalRepository.class);
        AgentApprovalExpiryService expiry = mock(AgentApprovalExpiryService.class);
        Instant firstExpiry = NOW.minusSeconds(20);
        Instant laterExpiry = NOW.minusSeconds(10);
        var newerIdFirst = candidate(105L, firstExpiry);
        var olderIdLater = candidate(101L, laterExpiry);
        when(approvals.listDueCandidates(NOW, Instant.EPOCH, 0L, 1)).thenReturn(List.of(newerIdFirst));
        when(approvals.listDueCandidates(NOW, firstExpiry, 105L, 1)).thenReturn(List.of(olderIdLater));
        when(approvals.listDueCandidates(NOW, laterExpiry, 101L, 1)).thenReturn(List.of());
        AgentApprovalExpiryReconciler reconciler = new AgentApprovalExpiryReconciler(
                approvals,
                expiry,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        reconciler.reconcile(1);
        reconciler.reconcile(1);
        reconciler.reconcile(1);

        verify(expiry).expire(newerIdFirst);
        verify(expiry).expire(olderIdLater);
        assertThat(reconciler.lastScannedApprovalId()).isZero();
        assertThat(reconciler.lastScannedExpiresAt()).isEqualTo(Instant.EPOCH);
    }

    private static AgentApprovalExpiryCandidate candidate(Long id) {
        return candidate(id, NOW);
    }

    private static AgentApprovalExpiryCandidate candidate(Long id, Instant expiresAt) {
        return new AgentApprovalExpiryCandidate(SCOPE, id, 3001L, 5001L, 7001L, expiresAt, 0L);
    }
}
