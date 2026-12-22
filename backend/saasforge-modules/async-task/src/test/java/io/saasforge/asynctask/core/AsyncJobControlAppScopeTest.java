package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AsyncJobControlAppScopeTest {
    @Test
    void wrongAppIsRejectedBeforeEveryAppControlAndCancellationDelegate() {
        var repository = mock(AsyncJobRepository.class);
        var trigger = mock(AsyncJobTrigger.class);
        var cancellation = mock(AsyncJobControlService.CancellationDelegate.class);
        var service = new AsyncJobControlService(repository,
                Clock.fixed(Instant.parse("2026-10-11T04:00:00Z"), ZoneOffset.UTC), trigger, cancellation);
        when(repository.findById(21L, 12L, 901L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.awaitInput(21L, 12L, 901L, "input")).isInstanceOf(AsyncJobNotFoundException.class);
        assertThatThrownBy(() -> service.resumeWaitingInput(21L, 12L, 901L)).isInstanceOf(AsyncJobNotFoundException.class);
        assertThatThrownBy(() -> service.isWaitingInput(21L, 12L, 901L)).isInstanceOf(AsyncJobNotFoundException.class);
        assertThatThrownBy(() -> service.timeoutWaitingInput(21L, 12L, 901L, "expired")).isInstanceOf(AsyncJobNotFoundException.class);
        assertThatThrownBy(() -> service.retry(21L, 12L, 901L)).isInstanceOf(AsyncJobNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(21L, 12L, 901L)).isInstanceOf(AsyncJobNotFoundException.class);
        verify(repository, never()).findById(21L, 901L);
        verify(repository, never()).findByIdForUpdate(21L, 901L);
        verifyNoInteractions(trigger, cancellation);
    }

    @Test
    void parksOnlyTheLockedRunningAttemptInsideTheOwningTransaction() {
        var repository = mock(AsyncJobRepository.class);
        var job = mock(AsyncJob.class);
        var hooks = mock(AsyncJobResultTransitionService.class);
        var now = Instant.parse("2026-11-18T04:00:00Z");
        var result = AsyncJobResult.waitingForInput("choose route", Map.of("checkpointId", "123"));
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.tenantId()).thenReturn(21L);
        when(job.sourceAppId()).thenReturn(11L);
        when(job.jobId()).thenReturn(901L);
        when(job.attempts()).thenReturn(2);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        when(job.versionNo()).thenReturn(8L);
        when(repository.findByIdForUpdate(21L, 11L, 901L)).thenReturn(Optional.of(job));
        when(repository.updateIfVersionMatches(job, 8L)).thenReturn(true);
        var service = new AsyncJobControlService(repository, Clock.fixed(now, ZoneOffset.UTC),
                mock(AsyncJobTrigger.class), hooks);
        assertThatThrownBy(() -> service.awaitRunningInput(job, 2, result)).isInstanceOf(IllegalStateException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> service.awaitRunningInput(job, 1, result)).isInstanceOf(IllegalStateException.class);
            verify(job, never()).markWaitingInput("choose route", result.resultPayload(), now);
            service.awaitRunningInput(job, 2, result);
            verify(job).markWaitingInput("choose route", result.resultPayload(), now);
            verify(repository).updateIfVersionMatches(job, 8L);
            verifyNoInteractions(hooks);
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(hooks).dispatchHooksAfterPersistence(job, result);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void returnedAggregateMustMatchAppEvenIfRepositoryViolatesItsContract() {
        var repository = mock(AsyncJobRepository.class);
        var trigger = mock(AsyncJobTrigger.class);
        var job = mock(AsyncJob.class);
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.tenantId()).thenReturn(21L);
        when(job.sourceAppId()).thenReturn(11L);
        when(repository.findById(21L, 12L, 901L)).thenReturn(Optional.of(job));
        var service = new AsyncJobControlService(repository, Clock.systemUTC(), trigger);
        assertThatThrownBy(() -> service.cancel(21L, 12L, 901L)).isInstanceOf(AsyncJobNotFoundException.class);
        verify(job, never()).cancel(org.mockito.ArgumentMatchers.any());
        verifyNoInteractions(trigger);
    }
}
