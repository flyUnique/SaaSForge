package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.reporting.application.port.ReportAsyncJobPort;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsyncTaskReportJobAdapterTest {

    @Test
    void submitsReportExecutionJobsWithThreadTriggerForLocalWorkerConsumption() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        AsyncJobControlService control = mock(AsyncJobControlService.class);
        when(jobs.submitOrGet(any(), any())).thenReturn(job());

        ReportAsyncJobPort.Submission submission =
                new AsyncTaskReportJobAdapter(jobs, control).submit(request());

        ArgumentCaptor<SubmitAsyncJobCommand> command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobs).submitOrGet(command.capture(), any());
        assertThat(command.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(submission).isEqualTo(new ReportAsyncJobPort.Submission(701L, 500L));
    }

    private static ReportAsyncJobPort.SubmitRequest request() {
        return new ReportAsyncJobPort.SubmitRequest(
                500L,
                1L,
                "platform",
                10L,
                9L,
                300L,
                "report-execution:500",
                ReportTriggerType.API,
                3,
                Duration.ofMinutes(5));
    }

    private static AsyncJob job() {
        return AsyncJob.create(
                10L,
                1L,
                701L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 9L),
                ReportExecutionAsyncJobHandler.JOB_TYPE,
                ReportExecutionAsyncJobHandler.BIZ_TYPE,
                "500",
                Map.of(
                        "executionId", "500",
                        "sourceAppCode", "platform"),
                3,
                "report-execution:500",
                AsyncJobTriggerMode.THREAD,
                0,
                Duration.ofMinutes(5),
                "trace",
                Instant.parse("2026-08-22T08:00:00Z"));
    }
}
