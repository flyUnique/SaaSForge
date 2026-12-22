package io.saasforge.agent.application.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusView;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobStatus;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

class AgentRunResumeCoordinatorTest {
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-09-26T00:00:00Z");
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final AgentRun run = mock(AgentRun.class);
    private final AsyncJobControlService control = mock(AsyncJobControlService.class);
    private final AgentRunHostService host = mock(AgentRunHostService.class);
    private final AgentAsyncJobStatusPort jobs = mock(AgentAsyncJobStatusPort.class);
    private final AgentRunResumeCoordinator service =
            new AgentRunResumeCoordinator(
                    runs, control, host, Clock.fixed(NOW, ZoneOffset.UTC), jobs);

    AgentRunResumeCoordinatorTest() {
        when(runs.findById(SCOPE, 1L)).thenReturn(Optional.of(run));
        when(run.asyncJobId()).thenReturn(2L);
        when(run.status()).thenReturn(AgentRunStatus.WAITING_APPROVAL);
        when(run.deadlineAt()).thenReturn(NOW.plusSeconds(60));
        when(jobs.find(11L, 2L)).thenReturn(Optional.of(job(22L)));
    }

    private AgentAsyncJobStatusView job(Long app) {
        return new AgentAsyncJobStatusView(
                11L,
                app,
                2L,
                AgentRunJobConstants.JOB_TYPE,
                AgentRunJobConstants.BIZ_TYPE,
                "1",
                AsyncJobStatus.WAITING_INPUT,
                NOW.plusSeconds(60));
    }

    @Test
    void committedApprovalWakesSameJobWithoutChangingRunOrPlanningAnotherTurn() {
        when(runs.approvalResumeReady(SCOPE, 1L)).thenReturn(true);
        when(control.isWaitingInput(11L, 22L, 2L)).thenReturn(true);
        var resumed = mock(AsyncJob.class);
        when(resumed.status()).thenReturn(AsyncJobStatus.PENDING);
        when(control.resumeWaitingInput(11L, 22L, 2L)).thenReturn(resumed);
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L)).isEqualTo(AgentRunResumeResult.RESUMED);
        verify(control).resumeWaitingInput(11L, 22L, 2L);
        verifyNoInteractions(host);
    }

    @Test
    void undecidedApprovalDoesNotWake() {
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L))
                .isEqualTo(AgentRunResumeResult.RUN_NOT_READY);
        verifyNoInteractions(control, host);
    }

    @Test
    void decisionBeforeWorkerWaitLeavesPersistedRunReadyForHookOrSweep() {
        when(runs.approvalResumeReady(SCOPE, 1L)).thenReturn(true);
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L))
                .isEqualTo(AgentRunResumeResult.JOB_NOT_WAITING);
        verifyNoInteractions(host);
    }

    @Test
    void unrelatedAppJobNeverWakes() {
        when(jobs.find(11L, 2L)).thenReturn(Optional.of(job(99L)));
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L))
                .isEqualTo(AgentRunResumeResult.STALE_OR_TERMINAL);
        verifyNoInteractions(control, host);
    }

    @Test
    void deadlineExpiresRunAndWaitingJob() {
        when(run.deadlineAt()).thenReturn(NOW);
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L))
                .isEqualTo(AgentRunResumeResult.STALE_OR_TERMINAL);
        verify(host).expire(SCOPE, 1L, "AGENT_RUN_TIMEOUT");
        verify(control).timeoutWaitingInput(11L, 22L, 2L, "AGENT_RUN_TIMEOUT");
    }

    @Test
    void terminalAndMismatchedJobAreIdempotent() {
        when(run.status()).thenReturn(AgentRunStatus.SUCCEEDED);
        assertThat(service.resumeIfReady(SCOPE, 1L, 2L))
                .isEqualTo(AgentRunResumeResult.STALE_OR_TERMINAL);
        assertThat(service.resumeIfReady(SCOPE, 1L, 3L))
                .isEqualTo(AgentRunResumeResult.STALE_OR_TERMINAL);
        verifyNoInteractions(control, host);
    }
}
