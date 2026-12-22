package io.saasforge.agent.application.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusView;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

class AgentRunDeliveryReconcilerTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void contributesBoundedCursorPassesToSharedAsyncJobScheduler() {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        AgentRunDeliveryReconciliationService service =
                mock(AgentRunDeliveryReconciliationService.class);
        var first =
                new io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate(
                        SCOPE, 101L, 7001L, 3L, NOW.plus(Duration.ofMinutes(5)));
        when(runs.listDeliveryReconciliationCandidates(0L, 1)).thenReturn(List.of(first));
        when(runs.listDeliveryReconciliationCandidates(101L, 1)).thenReturn(List.of());
        AgentRunDeliveryReconciler reconciler = new AgentRunDeliveryReconciler(runs, service);

        assertThat(reconciler).isInstanceOf(AsyncJobReconciliationContributor.class);
        ((AsyncJobReconciliationContributor) reconciler).reconcile(1);
        ((AsyncJobReconciliationContributor) reconciler).reconcile(1);

        verify(runs).listDeliveryReconciliationCandidates(0L, 1);
        verify(runs).listDeliveryReconciliationCandidates(101L, 1);
        assertThat(reconciler.lastScannedRunId()).isZero();
    }

    @Test
    void failedDeliveryFailsActiveRunWithSharedSafeCode() {
        AgentRunHostService coordinator = mock(AgentRunHostService.class);
        AgentRunDeliveryReconciliationService service =
                service(
                        runningRun(NOW.plus(Duration.ofMinutes(5))),
                        status(AsyncJobStatus.FAILED),
                        coordinator);

        service.reconcile(SCOPE, 3001L);

        verify(coordinator).fail(SCOPE, 3001L, "AGENT_DELIVERY_EXHAUSTED");
    }

    @Test
    void timeoutDeliveryExpiresRunAtDeadline() {
        AgentRunHostService coordinator = mock(AgentRunHostService.class);
        AgentRunDeliveryReconciliationService service =
                service(runningRun(NOW), status(AsyncJobStatus.TIMEOUT), coordinator);

        service.reconcile(SCOPE, 3001L);

        verify(coordinator).expire(SCOPE, 3001L, "AGENT_RUN_TIMEOUT");
    }

    @Test
    void scopeMismatchFailsActiveRunWithStableCode() {
        AgentRunHostService coordinator = mock(AgentRunHostService.class);
        AgentAsyncJobStatusView mismatched =
                new AgentAsyncJobStatusView(
                        SCOPE.tenantId(),
                        99L,
                        7001L,
                        AgentRunJobConstants.JOB_TYPE,
                        AgentRunJobConstants.BIZ_TYPE,
                        "3001",
                        AsyncJobStatus.FAILED,
                        NOW.plus(Duration.ofMinutes(5)));
        AgentRunDeliveryReconciliationService service =
                service(runningRun(NOW.plus(Duration.ofMinutes(5))), mismatched, coordinator);

        service.reconcile(SCOPE, 3001L);

        verify(coordinator).fail(SCOPE, 3001L, "AGENT_ASYNC_JOB_SCOPE_MISMATCH");
    }

    @Test
    void activeDeliveryStatusLeavesRunUntouched() {
        AgentRunHostService coordinator = mock(AgentRunHostService.class);
        AgentRunDeliveryReconciliationService service =
                service(
                        runningRun(NOW.plus(Duration.ofMinutes(5))),
                        status(AsyncJobStatus.RUNNING),
                        coordinator);

        service.reconcile(SCOPE, 3001L);

        verifyNoInteractions(coordinator);
    }

    private static AgentRunDeliveryReconciliationService service(
            AgentRun run, AgentAsyncJobStatusView job, AgentRunHostService coordinator) {
        AgentRunRepository runs = mock(AgentRunRepository.class);
        when(runs.findById(SCOPE, run.id())).thenReturn(Optional.of(run));
        return new AgentRunDeliveryReconciliationService(
                runs,
                (tenantId, asyncJobId) -> Optional.of(job),
                coordinator,
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(io.saasforge.asynctask.core.AsyncJobControlService.class));
    }

    private static AgentAsyncJobStatusView status(AsyncJobStatus status) {
        return new AgentAsyncJobStatusView(
                SCOPE.tenantId(),
                SCOPE.sourceAppId(),
                7001L,
                AgentRunJobConstants.JOB_TYPE,
                AgentRunJobConstants.BIZ_TYPE,
                "3001",
                status,
                NOW);
    }

    private static AgentRun runningRun(Instant deadlineAt) {
        return AgentRun.rehydrate(
                3001L,
                SCOPE,
                1001L,
                2001L,
                4001L,
                7001L,
                "run-idem-1",
                HASH,
                AgentRunStatus.RUNNING,
                new AgentRunIdentitySnapshot(
                        SCOPE.sourceAppId(),
                        "platform",
                        "Platform Console",
                        1L,
                        SCOPE.tenantId(),
                        PrincipalType.SYS_USER,
                        501L,
                        AuthenticationMethod.BEARER,
                        9001L,
                        "trace-1",
                        HASH,
                        HASH,
                        HASH,
                        HASH),
                NOW.minus(Duration.ofMinutes(1)),
                deadlineAt,
                NOW,
                null,
                null,
                null,
                7L,
                8L);
    }
}
