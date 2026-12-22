package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.util.Objects;

public final class MicrometerDataExchangeMetrics implements DataExchangeMetrics {

    private static final String UNKNOWN = "UNKNOWN";

    private final MeterRegistry registry;

    public MicrometerDataExchangeMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void jobCompleted(String jobType, AsyncJobStatus status, ExchangeBusinessOutcome businessOutcome) {
        Counter.builder("data.exchange.jobs.completed")
                .tag("jobType", jobType == null ? UNKNOWN : jobType)
                .tag("status", status == null ? UNKNOWN : status.name())
                .tag("businessOutcome", businessOutcome == null ? UNKNOWN : businessOutcome.name())
                .register(registry)
                .increment();
    }
}
