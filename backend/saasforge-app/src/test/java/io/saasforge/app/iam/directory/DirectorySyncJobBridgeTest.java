package io.saasforge.app.iam.directory;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;

class DirectorySyncJobBridgeTest {
    @Test void refusesPayloadScopeOverridesBeforeCallingApplicationService() {
        var sync = mock(DirectorySyncApplicationService.class);
        var job = mock(AsyncJob.class);
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.payload()).thenReturn(Map.of("runId", "11", "sourceAppId", "2"));
        var handler = new DirectorySyncAsyncJobHandler(sync, id -> new AppContext(id, "platform", "Platform", 0L));
        org.assertj.core.api.Assertions.assertThat(handler.handle(job).retryable()).isFalse();
        org.mockito.Mockito.verifyNoInteractions(sync);
    }
    @Test void checksCurrentDurableAttemptInsteadOfWorkerPayload() {
        var jobs = mock(AsyncJobRepository.class); var tenants = mock(IamTenantService.class);
        var job = mock(AsyncJob.class);
        when(jobs.findById(2L, 1L, 21L)).thenReturn(Optional.of(job));
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING); when(job.attempts()).thenReturn(3);
        var authority = new DirectorySyncJobAuthority(jobs, tenants);
        assertThatThrownBy(() -> authority.requireCurrent(new DirectorySyncExecution(11L, 21L, 2,
                new AppContext(1L, "platform", "Platform", 0L), 2L, 1L))).isInstanceOf(IllegalStateException.class);
        org.mockito.Mockito.verifyNoInteractions(tenants);
    }
    @Test void keepsRunOpenDuringJobRetryAndClosesOnlyFromTerminalFact() {
        var jdbc = mock(JdbcOperations.class);
        var runs = mock(DirectorySyncRunRepository.class); var jobs = mock(AsyncJobRepository.class);
        var sync = mock(DirectorySyncApplicationService.class); var job = mock(AsyncJob.class);
        var run = DirectorySyncRun.queued(11L, new DirectorySourceKey("employees", "company-a"), 1L, 2L, "request",
                MetadataMaintenanceActor.system("schedule:31:trigger:41"), Instant.parse("2026-10-14T00:00:00Z")).attachJob(21L);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<DirectorySyncJobReconciler.TerminalRun>>any(),
                eq(DirectorySyncAsyncSubmitter.JOB_TYPE), eq(100)))
                .thenReturn(List.of(new DirectorySyncJobReconciler.TerminalRun(1L, 2L, 11L, 21L)));
        when(runs.findScoped(1L, 2L, 11L)).thenReturn(Optional.of(run));
        when(job.jobType()).thenReturn(DirectorySyncAsyncSubmitter.JOB_TYPE);
        when(job.bizType()).thenReturn(DirectorySyncAsyncSubmitter.JOB_TYPE);
        when(job.bizId()).thenReturn("11");
        when(jobs.findById(2L, 1L, 21L)).thenReturn(Optional.of(job));
        when(job.status()).thenReturn(AsyncJobStatus.WAITING_RETRY); when(job.jobId()).thenReturn(21L);
        var reconciler = new DirectorySyncJobReconciler(jdbc, runs, jobs, sync);
        reconciler.reconcile(100);
        verify(sync, never()).reconcileTerminalJob(any(), anyLong(), anyString());
        when(job.status()).thenReturn(AsyncJobStatus.FAILED);
        reconciler.reconcile(100);
        verify(sync).reconcileTerminalJob(run, 21L, "DIRECTORY_JOB_FAILED");
    }
}
