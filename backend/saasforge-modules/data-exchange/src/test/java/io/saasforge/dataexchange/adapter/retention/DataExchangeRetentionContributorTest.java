package io.saasforge.dataexchange.adapter.retention;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DataExchangeRetentionContributorTest {

    private static final Long TENANT_ID = 7L;
    private static final Long CURRENT_JOB_ID = 991L;
    private static final Instant NOW = Instant.parse("2026-08-09T00:00:00Z");
    private static final Instant CUTOFF = NOW.minus(Duration.ofDays(365));

    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final ExchangeFilePort files = mock(ExchangeFilePort.class);
    private final AsyncJobControlService control = mock(AsyncJobControlService.class);
    private final DataExchangeRetentionContributor contributor =
            new DataExchangeRetentionContributor(jobs, files, control, () -> null);

    @Test
    void findsTerminalJobsWithStableCursorAndOneYearPolicy() {
        AsyncJob job = terminalJob(10L, DataExchangeExportApplicationService.JOB_TYPE, CUTOFF.minusSeconds(1));
        when(jobs.findRetentionCandidates(TENANT_ID, 1L, DataExchangeRetentionContributor.JOB_TYPES, DataExchangeRetentionContributor.TERMINAL_STATUSES, CUTOFF, null, null, 10, CURRENT_JOB_ID)).thenReturn(List.of(job));

        RetentionCandidateBatch batch = contributor.findCandidates(context(), null, 10);

        assertThat(contributor.targetCode()).isEqualTo("data-exchange-job");
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(365));
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(job.finishedAt(), 10L));
    }

    @Test
    void deletesFilesBeforeTenantSafeTerminalJobDeletion() {
        AsyncJob job = terminalJob(10L, DataExchangeExportApplicationService.JOB_TYPE, CUTOFF.minusSeconds(1));
        when(jobs.findById(TENANT_ID, 1L, 10L)).thenReturn(Optional.of(job));
        when(control.deleteTerminal(TENANT_ID, 1L, 10L)).thenReturn(true);

        RetentionMutationResult result = contributor.apply(context(), RetentionAction.DELETE, List.of(10L));

        assertThat(result.deletedCount()).isEqualTo(1);
        InOrder order = inOrder(files, control);
        order.verify(files).deleteJobFiles(
                TENANT_ID,
                1L,
                10L,
                Set.of(
                        ExchangeFileRole.IMPORT_SOURCE,
                        ExchangeFileRole.EXPORT_RESULT,
                        ExchangeFileRole.IMPORT_ERROR_REPORT
                ),
                "data_retention_cleanup"
        );
        order.verify(control).deleteTerminal(TENANT_ID, 1L, 10L);
    }

    @Test
    void mutationRechecksJobTypeAndCutoffBeforeDeletingFiles() {
        AsyncJob unrelated = terminalJob(10L, "pdf_generate", CUTOFF.minusSeconds(1));
        AsyncJob tooNew = terminalJob(11L, DataExchangeExportApplicationService.JOB_TYPE, CUTOFF.plusSeconds(1));
        when(jobs.findById(TENANT_ID, 1L, 10L)).thenReturn(Optional.of(unrelated));
        when(jobs.findById(TENANT_ID, 11L)).thenReturn(Optional.of(tooNew));

        RetentionMutationResult result = contributor.apply(
                context(),
                RetentionAction.DELETE,
                List.of(10L, 11L)
        );

        assertThat(result.deletedCount()).isZero();
        verify(files, never()).deleteJobFiles(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anySet(),
                org.mockito.ArgumentMatchers.anyString()
        );
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(TENANT_ID, 1L, CURRENT_JOB_ID, NOW, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private static AsyncJob terminalJob(Long jobId, String jobType, Instant finishedAt) {
        Instant createdAt = finishedAt.minusSeconds(30);
        return AsyncJob.rehydrate(TENANT_ID, 1L, jobId, AsyncJobRequester.system(), jobType, "data_exchange_template_version", "501", Map.of(), 1, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-data-exchange", createdAt, List.of(), AsyncJobStatus.SUCCEEDED, 1, 100, "finished", Map.of(), null, createdAt, createdAt.plusSeconds(1), finishedAt, finishedAt, 0L);
    }
}
