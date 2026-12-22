package io.saasforge.dataexchange.adapter.retention;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataExchangeAsyncJobRetentionGuardTest {

    @Test
    void blocksDataExchangeJobsUntilTheirFilesAreCleaned() {
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        DataExchangeAsyncJobRetentionGuard guard = new DataExchangeAsyncJobRetentionGuard(jobs);
        AsyncJob exchangeJob = mock(AsyncJob.class);
        AsyncJob otherJob = mock(AsyncJob.class);
        when(exchangeJob.jobType()).thenReturn("data_exchange_export");
        when(otherJob.jobType()).thenReturn("pdf_generate");
        when(exchangeJob.jobId()).thenReturn(10L);
        when(otherJob.jobId()).thenReturn(11L);
        when(jobs.findByIds(7L, Set.of(10L, 11L))).thenReturn(List.of(exchangeJob, otherJob));

        assertThat(guard.supports("async-job")).isTrue();
        assertThat(guard.supports("async-job-failed")).isTrue();
        assertThat(guard.blockedResourceIds(7L, Set.of(10L, 11L), Instant.EPOCH)).containsExactly(10L);
    }
}
