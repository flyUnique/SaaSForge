package io.saasforge.reporting.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.reporting.application.execution.ReportExecutionWorkerService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportExecutionAsyncJobHandlerTest {

    @Test
    void mismatchedBizIdentityIsPermanentAndNeverInvokesTheWorker() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        ReportExecutionAsyncJobHandler handler = new ReportExecutionAsyncJobHandler(worker);
        AsyncJob job = job("501", Map.of("executionId", "500", "sourceAppCode", "platform"));

        AsyncJobResult result = handler.handle(job);

        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        verifyNoInteractions(worker);
    }

    @Test
    void retryableWorkerFailureKeepsOnlyStableBoundedDiagnostics() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        when(worker.execute(1L, 10L, 500L, 600L, "platform", 0))
                .thenReturn(ReportExecutionWorkerService.WorkerResult.failure(
                        500L, "REPORT_BI_TIMEOUT", "REPORT_BI_TIMEOUT", true));
        ReportExecutionAsyncJobHandler handler = new ReportExecutionAsyncJobHandler(worker);

        AsyncJobResult result = handler.handle(job("500",
                Map.of("executionId", "500", "sourceAppCode", "platform")));

        assertThat(result.retryable()).isTrue();
        assertThat(result.resultPayload()).containsOnlyKeys("errorCode");
        assertThat(result.errorMessage()).isEqualTo("REPORT_BI_TIMEOUT");
    }

    @Test
    void extraPayloadFieldsAreRejectedBeforeWorkerInvocation() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        ReportExecutionAsyncJobHandler handler = new ReportExecutionAsyncJobHandler(worker);

        AsyncJobResult result = handler.handle(job("500", Map.of(
                "executionId", "500", "sourceAppCode", "platform", "parameters", "forbidden")));

        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        verifyNoInteractions(worker);
    }

    @Test
    void permanentWorkerFailureIsNotScheduledForRetry() {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        when(worker.execute(1L, 10L, 500L, 600L, "platform", 0))
                .thenReturn(ReportExecutionWorkerService.WorkerResult.failure(
                        500L, "REPORT_FORBIDDEN", "REPORT_FORBIDDEN", false));

        AsyncJobResult result = new ReportExecutionAsyncJobHandler(worker).handle(job("500",
                Map.of("executionId", "500", "sourceAppCode", "platform")));

        assertThat(result.retryable()).isFalse();
        assertThat(result.resultPayload()).containsEntry("errorCode", "REPORT_FORBIDDEN");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"+500", "0500", "000500", "5e2", "9223372036854775808", "-500", "0"})
    void noncanonicalExecutionIdsNeverReachTheWorker(String value) {
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        AsyncJobResult result = new ReportExecutionAsyncJobHandler(worker).handle(job(value,
                Map.of("executionId", value, "sourceAppCode", "platform")));
        verifyNoInteractions(worker);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"500", "9223372036854775807"})
    void canonicalExecutionIdsIncludingMaxLongPreserveExactWorkerIdentityAndResult(String value) {
        long id = Long.parseLong(value);
        ReportExecutionWorkerService worker = mock(ReportExecutionWorkerService.class);
        when(worker.execute(1L, 10L, id, 600L, "platform", 0))
                .thenReturn(ReportExecutionWorkerService.WorkerResult.success(id, 700L, "digest"));
        AsyncJobResult result = new ReportExecutionAsyncJobHandler(worker).handle(job(value,
                Map.of("executionId", value, "sourceAppCode", "platform")));
        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("executionId", value).containsEntry("snapshotId", "700");
        org.mockito.Mockito.verify(worker).execute(1L, 10L, id, 600L, "platform", 0);
    }

    private static AsyncJob job(String bizId, Map<String, Object> payload) {
        return AsyncJob.create(10L, 1L, 600L, AsyncJobRequester.system(),
                ReportExecutionAsyncJobHandler.JOB_TYPE, ReportExecutionAsyncJobHandler.BIZ_TYPE,
                bizId, payload, 3, "key", AsyncJobTriggerMode.SCHEDULED, 0,
                java.time.Duration.ofMinutes(15), "trace", Instant.parse("2026-08-21T12:00:00Z"));
    }
}
