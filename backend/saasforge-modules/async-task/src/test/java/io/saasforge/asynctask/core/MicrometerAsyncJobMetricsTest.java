package io.saasforge.asynctask.core;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerAsyncJobMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerAsyncJobMetrics metrics = new MicrometerAsyncJobMetrics(registry);

    @Test
    void recordsSubmittedJobWithoutHighCardinalityTags() {
        metrics.recordSubmitted("pdf_generate", "order");

        assertThat(registry.get("saasforge.async.job.submitted")
                .tag("job_type", "pdf_generate")
                .tag("biz_type", "order")
                .counter()
                .count()).isEqualTo(1.0);
    }

    @Test
    void recordsExecutionDurationAndRetry() {
        metrics.recordExecution("pdf_generate", AsyncJobStatus.SUCCEEDED, Duration.ofMillis(30));
        metrics.recordRetry("pdf_generate");

        assertThat(registry.get("saasforge.async.job.duration")
                .tag("job_type", "pdf_generate")
                .tag("status", "SUCCEEDED")
                .timer()
                .count()).isEqualTo(1);
        assertThat(registry.get("saasforge.async.job.retry")
                .tag("job_type", "pdf_generate")
                .counter()
                .count()).isEqualTo(1.0);
    }
}
