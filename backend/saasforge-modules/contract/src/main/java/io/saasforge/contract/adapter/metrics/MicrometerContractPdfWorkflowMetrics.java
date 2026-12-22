package io.saasforge.contract.adapter.metrics;

import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

public final class MicrometerContractPdfWorkflowMetrics implements ContractPdfWorkflowMetrics {

    private static final String DURATION_NAME = "saasforge.contract.pdf.duration";
    private static final String KEYWORD_NAME = "saasforge.contract.keyword.match";

    private final MeterRegistry registry;

    public MicrometerContractPdfWorkflowMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void recordDuration(Flow flow, Phase phase, Outcome outcome, Duration duration) {
        Objects.requireNonNull(duration, "duration must not be null");
        Timer.builder(DURATION_NAME)
                .tag("flow", tag(flow))
                .tag("phase", tag(phase))
                .tag("outcome", tag(outcome))
                .register(registry)
                .record(duration.isNegative() ? Duration.ZERO : duration);
    }

    @Override
    public void recordKeywordOutcome(Flow flow, KeywordOutcome outcome) {
        Counter.builder(KEYWORD_NAME)
                .tag("flow", tag(flow))
                .tag("outcome", tag(outcome))
                .register(registry)
                .increment();
    }

    private static String tag(Enum<?> value) {
        return Objects.requireNonNull(value, "metric tag enum must not be null")
                .name()
                .toLowerCase(Locale.ROOT);
    }
}
