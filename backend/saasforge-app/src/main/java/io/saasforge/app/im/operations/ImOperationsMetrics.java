package io.saasforge.app.im.operations;

import io.saasforge.im.core.ImFeedback;
import io.saasforge.im.port.ImOperationsMetricsPort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

/** Finite-tag IM operation telemetry. IDs, content, URLs and caller strings are never labels. */
public final class ImOperationsMetrics implements ImOperationsMetricsPort {
    private final MeterRegistry registry;

    public ImOperationsMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void feedback(ImFeedback.Rating rating, boolean replayed) {
        Counter.builder("saasforge.im.feedback.submissions")
                .tag("rating", rating.name().toLowerCase(java.util.Locale.ROOT))
                .tag("outcome", replayed ? "replayed" : "recorded")
                .register(registry)
                .increment();
    }

    @Override
    public void diagnostic(QueryKind kind, boolean success, Duration duration) {
        String boundedKind = kind.name().toLowerCase(java.util.Locale.ROOT);
        Timer.builder("saasforge.im.diagnostics")
                .tag("kind", boundedKind)
                .tag("outcome", success ? "success" : "failure")
                .register(registry)
                .record(duration.isNegative() ? Duration.ZERO : duration);
    }
}
