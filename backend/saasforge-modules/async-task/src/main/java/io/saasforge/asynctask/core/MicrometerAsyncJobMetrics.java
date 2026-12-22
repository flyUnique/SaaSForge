package io.saasforge.asynctask.core;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

public final class MicrometerAsyncJobMetrics implements AsyncJobMetrics {

    private final MeterRegistry meterRegistry;

    public MicrometerAsyncJobMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    @Override
    public void recordSubmitted(String jobType, String bizType) {
        Counter.builder("saasforge.async.job.submitted")
                .tag("job_type", jobType)
                .tag("biz_type", bizType)
                .register(meterRegistry)
                .increment();
    }

    @Override
    public void recordExecution(String jobType, AsyncJobStatus status, Duration duration) {
        Timer.builder("saasforge.async.job.duration")
                .tag("job_type", jobType)
                .tag("status", status.name())
                .register(meterRegistry)
                .record(duration);
    }

    @Override
    public void recordRetry(String jobType) {
        Counter.builder("saasforge.async.job.retry")
                .tag("job_type", jobType)
                .register(meterRegistry)
                .increment();
    }
}
