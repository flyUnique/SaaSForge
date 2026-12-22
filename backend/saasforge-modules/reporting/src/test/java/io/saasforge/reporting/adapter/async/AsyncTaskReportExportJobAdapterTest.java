package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.reporting.application.port.ReportExportAsyncJobPort;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncTaskReportExportJobAdapterTest {

    @Test
    void submitsReportExportJobsWithThreadTriggerForLocalWorkerConsumption() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 10L, 1L, "scoped-key")).thenReturn(Optional.empty());
        when(jobs.submit(any(), any())).thenReturn(job(900L, 9L));

        ReportExportAsyncJobPort.Submission submission =
                new AsyncTaskReportExportJobAdapter(jobs, mock(AsyncJobRepository.class), () -> true).submit(request(900L));

        ArgumentCaptor<SubmitAsyncJobCommand> command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobs).submit(command.capture(), any());
        assertThat(command.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(command.getValue().payload()).containsEntry("storageProtocol", "REPORT_EXPORT_MANAGED_V1");
        assertThat(submission).isEqualTo(new ReportExportAsyncJobPort.Submission(701L, 900L, true));
    }

    @Test
    void returnsCanonicalExportIdFromAnExistingIdempotentJob() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        AsyncJob existing = job(900L, 9L);
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 10L, 1L, "scoped-key")).thenReturn(Optional.of(existing));

        ReportExportAsyncJobPort.Submission submission =
                new AsyncTaskReportExportJobAdapter(jobs, mock(AsyncJobRepository.class), () -> true).submit(request(802L));

        assertThat(submission.asyncJobId()).isEqualTo(701L);
        assertThat(submission.exportId()).isEqualTo(900L);
        assertThat(submission.created()).isFalse();
        verify(jobs, never()).submit(any(), any());
    }

    @Test
    void rejectsPredecessorJobForManagedSubmission() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 10L, 1L, "scoped-key"))
                .thenReturn(Optional.of(job(900L, 9L, false)));

        assertThatThrownBy(() -> new AsyncTaskReportExportJobAdapter(jobs, mock(AsyncJobRepository.class), () -> true).submit(request(802L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another report export");
        verify(jobs, never()).submit(any(), any());
    }

    @Test
    void rejectsAnExistingJobOwnedByAnotherPrincipal() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 10L, 1L, "scoped-key"))
                .thenReturn(Optional.of(job(900L, 99L)));

        assertThatThrownBy(() -> new AsyncTaskReportExportJobAdapter(jobs, mock(AsyncJobRepository.class), () -> true).submit(request(802L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another report export");
    }

    private static ReportExportAsyncJobPort.SubmitRequest request(Long candidateId) {
        return new ReportExportAsyncJobPort.SubmitRequest(
                candidateId, 401L, 1L, "platform", 10L, 9L,
                ReportExportFormat.XLSX, "scoped-key", 3, Duration.ofMinutes(5));
    }

    private static AsyncJob job(Long exportId, Long principalId) {
        return job(exportId, principalId, true);
    }

    private static AsyncJob job(Long exportId, Long principalId, boolean managed) {
        return AsyncJob.create(
                10L,
                1L,
                701L,
                new AsyncJobRequester(PrincipalType.SYS_USER, principalId),
                ReportExportAsyncJobHandler.JOB_TYPE,
                ReportExportAsyncJobHandler.BIZ_TYPE,
                exportId.toString(),
                ReportExportAttempt.payload(exportId, 401L, "platform", managed),
                3,
                "scoped-key",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(5),
                "trace",
                Instant.parse("2026-08-22T08:00:00Z"));
    }
}
