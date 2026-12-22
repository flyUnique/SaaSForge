package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DataExchangeJobAuditAndMetricsTest {

    @Test
    void micrometerMetricsUseLowCardinalitySafeTagsOnly() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        DataExchangeMetrics metrics = new MicrometerDataExchangeMetrics(registry);

        metrics.jobCompleted(
                "data_exchange_import",
                AsyncJobStatus.SUCCEEDED,
                ExchangeBusinessOutcome.IMPORTED
        );

        assertThat(registry.find("data.exchange.jobs.completed").counter()).isNotNull();
        assertThat(registry.get("data.exchange.jobs.completed").counter().getId().getTags())
                .extracting(tag -> tag.getKey() + "=" + tag.getValue())
                .containsExactlyInAnyOrder(
                        "jobType=data_exchange_import",
                        "status=SUCCEEDED",
                        "businessOutcome=IMPORTED"
                );
    }

    @Test
    void asyncJobHookRecordsDataExchangeTerminalJobsOnly() {
        RecordingMetrics metrics = new RecordingMetrics();
        DataExchangeMetricsAsyncJobHook hook = new DataExchangeMetricsAsyncJobHook(metrics);

        hook.onSucceeded(job(
                "data_exchange_import",
                AsyncJobStatus.SUCCEEDED,
                Map.of("businessOutcome", "IMPORTED")
        ));
        hook.onFailed(job(
                "pdf_generate",
                AsyncJobStatus.FAILED,
                Map.of("businessOutcome", "EXPORTED")
        ));
        hook.onFailed(job("data_exchange_export", AsyncJobStatus.FAILED, Map.of()));

        assertThat(metrics.records).containsExactly(
                "data_exchange_import:SUCCEEDED:IMPORTED",
                "data_exchange_export:FAILED:null"
        );
    }

    private static AsyncJob job(
            String jobType,
            AsyncJobStatus status,
            Map<String, Object> resultPayload
    ) {
        Instant now = Instant.parse("2026-07-16T08:00:00Z");
        return AsyncJob.rehydrate(101L, 1L, 9001L, new AsyncJobRequester(PrincipalType.SYS_USER, 7001L), jobType, "data_exchange_template_version", "501", Map.of(), 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-metrics", now, List.of(), status, 1, 100, "finished", resultPayload, null, now, now, now.plusSeconds(1), now.plusSeconds(1), 0L);
    }

    private static final class RecordingMetrics implements DataExchangeMetrics {

        private final List<String> records = new ArrayList<>();

        @Override
        public void jobCompleted(
                String jobType,
                AsyncJobStatus status,
                ExchangeBusinessOutcome businessOutcome
        ) {
            records.add(jobType + ":" + status + ":" + businessOutcome);
        }
    }
}
