package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.reporting.application.export.ReportExportWorkerService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportExportAsyncJobHandlerTest {

    @Test
    void missingExportRowIsReportedAsRetryable() {
        ReportExportWorkerService worker = mock(ReportExportWorkerService.class);
        when(worker.execute(new ReportExportAttempt(1L, 10L, 701L, 801L, 401L, "platform", 9L, 1, Instant.EPOCH, false))).thenReturn(
                ReportExportWorkerService.WorkerResult.failure(
                        801L, "REPORT_EXPORT_NOT_READY", true));
        AsyncJob job = mock(AsyncJob.class);
        when(job.jobType()).thenReturn(ReportExportAsyncJobHandler.JOB_TYPE);
        when(job.bizType()).thenReturn(ReportExportAsyncJobHandler.BIZ_TYPE);
        when(job.sourceAppId()).thenReturn(1L);
        when(job.tenantId()).thenReturn(10L);
        when(job.jobId()).thenReturn(701L);
        when(job.bizId()).thenReturn("801");
        when(job.requestedBy()).thenReturn(new AsyncJobRequester(PrincipalType.SYS_USER, 9L));
        when(job.executionScope()).thenReturn(ExecutionScope.APP);
        when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
        when(job.attempts()).thenReturn(1);
        when(job.startedAt()).thenReturn(Instant.EPOCH);
        when(job.payload()).thenReturn(Map.of(
                "exportId", "801", "snapshotId", "401", "sourceAppCode", "platform"));

        AsyncJobResult result = new ReportExportAsyncJobHandler(worker).handle(job);

        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).isEqualTo("REPORT_EXPORT_NOT_READY");
    }
}
