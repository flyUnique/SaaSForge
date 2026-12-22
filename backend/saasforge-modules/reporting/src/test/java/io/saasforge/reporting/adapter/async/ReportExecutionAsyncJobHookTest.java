package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportExecutionAsyncJobHookTest {

    @Test
    void terminalFailureDelegatesTheBoundedResultToTheApplicationService() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        AsyncJob job = failedJob();
        when(job.status()).thenReturn(AsyncJobStatus.FAILED);
        when(job.jobType()).thenReturn(ReportExecutionAsyncJobHandler.JOB_TYPE);
        when(job.bizType()).thenReturn(ReportExecutionAsyncJobHandler.BIZ_TYPE);
        when(job.bizId()).thenReturn("500");
        when(job.tenantId()).thenReturn(10L);
        when(job.sourceAppId()).thenReturn(1L);
        when(job.jobId()).thenReturn(600L);
        when(job.payload()).thenReturn(Map.of("sourceAppCode", "platform"));
        when(job.resultPayload()).thenReturn(Map.of("errorCode", "REPORT_BI_TIMEOUT"));
        when(job.lastError()).thenReturn("REPORT_BI_TIMEOUT");
        when(job.traceId()).thenReturn("trace-terminal");

        new ReportExecutionAsyncJobHook(worker).onFailed(job);

        verify(worker).failTerminal(1L, 10L, 500L, 600L,
                "REPORT_BI_TIMEOUT", "REPORT_BI_TIMEOUT", "trace-terminal", "platform");
    }

    @Test
    void terminalFailureDoesNotSwallowApplicationTransitionFailures() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        AsyncJob job = failedJob();
        when(job.status()).thenReturn(AsyncJobStatus.FAILED);
        when(job.jobType()).thenReturn(ReportExecutionAsyncJobHandler.JOB_TYPE);
        when(job.bizType()).thenReturn(ReportExecutionAsyncJobHandler.BIZ_TYPE);
        when(job.bizId()).thenReturn("500");
        when(job.tenantId()).thenReturn(10L);
        when(job.sourceAppId()).thenReturn(1L);
        when(job.jobId()).thenReturn(600L);
        when(job.payload()).thenReturn(Map.of("sourceAppCode", "platform"));
        when(job.resultPayload()).thenReturn(Map.of("errorCode", "REPORT_INTERNAL_FAILURE"));
        when(job.lastError()).thenReturn("REPORT_INTERNAL_FAILURE");
        when(job.traceId()).thenReturn("trace-terminal");
        doThrow(new IllegalStateException("transition failed"))
                .when(worker).failTerminal(1L, 10L, 500L, 600L,
                        "REPORT_INTERNAL_FAILURE", "REPORT_INTERNAL_FAILURE", "trace-terminal", "platform");

        assertThatThrownBy(() -> new ReportExecutionAsyncJobHook(worker).onFailed(job))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("transition failed");
    }

    @Test
    void retryScheduledDoesNotFailTheRunningExecution() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);

        new ReportExecutionAsyncJobHook(worker).onRetryScheduled(failedJob());

        verify(worker, never()).failTerminal(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private static AsyncJob failedJob() {
        return mock(AsyncJob.class);
    }
}
