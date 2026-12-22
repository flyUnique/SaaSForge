package io.saasforge.retention.adapter.asynctask;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.retention.core.RetentionTargetSummary;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

class DataRetentionAsyncJobHandlerTest {

    private static final Instant STARTED_AT = Instant.parse("2026-01-02T03:04:05Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-01-02T03:05:05Z");

    @Test
    void returnsRetryableFailureWithSafeSummaryWhenAnyTargetFails() {
        RetentionCleanupCoordinator coordinator = mock(RetentionCleanupCoordinator.class);
        RetentionRunSummary summary = new RetentionRunSummary(
                false,
                STARTED_AT,
                FINISHED_AT,
                1,
                1,
                0,
                0,
                0,
                1,
                false,
                Map.of("audit-log-security", new RetentionTargetSummary(1, 0, 0, 0, true,
                        "DATA_RETENTION_TARGET_FAILED"))
        );
        when(coordinator.run(eq(new RetentionRunRequest(false, Set.of("audit-log-security"))), org.mockito.ArgumentMatchers.any(AsyncJob.class)))
                .thenReturn(summary);
        DataRetentionAsyncJobHandler handler = new DataRetentionAsyncJobHandler(coordinator);

        AsyncJobResult result = handler.handle(job(
                991L,
                Map.of("dryRun", false, "targetCodes", Set.of("audit-log-security"))
        ));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.resultPayload()).containsEntry("failedTargetCount", 1L);
        assertThat(result.resultPayload().toString())
                .doesNotContain("jobId", "resourceId", "991", "database");
        verify(coordinator).run(eq(new RetentionRunRequest(false, Set.of("audit-log-security"))), org.mockito.ArgumentMatchers.any(AsyncJob.class));
    }

    @Test
    void rejectsNonBooleanDryRunWithoutCallingCoordinator() {
        RetentionCleanupCoordinator coordinator = mock(RetentionCleanupCoordinator.class);
        DataRetentionAsyncJobHandler handler = new DataRetentionAsyncJobHandler(coordinator);

        AsyncJobResult result = handler.handle(job(992L, Map.of("dryRun", "yes")));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("DATA_RETENTION_PAYLOAD_INVALID");
    }

    @Test
    void executesPlatformCleanupWithoutInventingSourceApp() {
        RetentionCleanupCoordinator coordinator = mock(RetentionCleanupCoordinator.class);
        RetentionRunSummary summary = new RetentionRunSummary(false, STARTED_AT, FINISHED_AT,
                0, 0, 0, 0, 0, 0, false, Map.of());
        when(coordinator.run(eq(new RetentionRunRequest(false, Set.of())), org.mockito.ArgumentMatchers.any(AsyncJob.class))).thenReturn(summary);
        AsyncJob platformJob = mock(AsyncJob.class);
        when(platformJob.tenantId()).thenReturn(1L);
        when(platformJob.sourceAppId()).thenReturn(null);
        when(platformJob.jobId()).thenReturn(993L);
        when(platformJob.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.PLATFORM);
        when(platformJob.payload()).thenReturn(Map.of("dryRun", false));

        AsyncJobResult result = new DataRetentionAsyncJobHandler(coordinator).handle(platformJob);

        assertThat(result.succeeded()).isTrue();
    }

    @Test
    void reschedulesTheSameJobWhenItsCleanupBudgetIsExhausted() {
        RetentionCleanupCoordinator coordinator = mock(RetentionCleanupCoordinator.class);
        var summary = new RetentionRunSummary(false, STARTED_AT, FINISHED_AT,
                1, 1, 0, 1, 0, 0, true, Map.of());
        when(coordinator.run(eq(new RetentionRunRequest(false, Set.of())), org.mockito.ArgumentMatchers.any(AsyncJob.class)))
                .thenReturn(summary);
        var result = new DataRetentionAsyncJobHandler(coordinator).handle(job(994L, Map.of()));
        assertThat(result.outcome()).isEqualTo(io.saasforge.asynctask.core.AsyncJobResultOutcome.RESCHEDULE);
        assertThat(result.retryable()).isFalse();
    }

    private static AsyncJob job(Long jobId, Map<String, Object> payload) {
        AsyncJob job = mock(AsyncJob.class);
        when(job.tenantId()).thenReturn(1L);
        when(job.sourceAppId()).thenReturn(null);
        when(job.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.PLATFORM);
        when(job.jobId()).thenReturn(jobId);
        when(job.payload()).thenReturn(payload);
        return job;
    }
}
