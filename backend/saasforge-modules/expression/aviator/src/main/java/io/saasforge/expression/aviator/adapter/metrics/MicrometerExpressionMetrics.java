package io.saasforge.expression.aviator.adapter.metrics;

import io.saasforge.expression.port.ExpressionMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;

public final class MicrometerExpressionMetrics implements ExpressionMetrics {
    private static final String PREFIX = "saasforge.expression.";

    private final MeterRegistry registry;

    public MicrometerExpressionMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void compile(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration) {
        Tags tags = outcomeTags(provider, dialect, profile, outcome, error);
        Counter.builder(PREFIX + "compile.total").tags(tags).register(registry).increment();
        Timer.builder(PREFIX + "compile.duration").tags(tags).register(registry).record(duration);
    }

    @Override
    public void evaluate(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration) {
        Tags tags = outcomeTags(provider, dialect, profile, outcome, error);
        Counter.builder(PREFIX + "evaluate.total").tags(tags).register(registry).increment();
        Timer.builder(PREFIX + "evaluate.duration").tags(tags).register(registry).record(duration);
    }

    @Override
    public void rejected(
            String provider,
            String dialect,
            String profile,
            Phase phase,
            Error error) {
        Counter.builder(PREFIX + "rejected.total")
                .tags(baseTags(provider, dialect, profile)
                        .and("phase", required(phase, "phase").name())
                        .and("errorCode", required(error, "error").name()))
                .register(registry)
                .increment();
    }

    @Override
    public void cacheRequest(
            String provider,
            String dialect,
            String profile,
            CacheOutcome outcome) {
        cacheCounter("cache.requests", provider, dialect, profile, outcome);
    }

    @Override
    public void cacheEviction(
            String provider,
            String dialect,
            String profile,
            EvictionOutcome outcome) {
        cacheCounter("cache.evictions", provider, dialect, profile, outcome);
    }

    private void cacheCounter(
            String metric,
            String provider,
            String dialect,
            String profile,
            Enum<?> outcome) {
        Counter.builder(PREFIX + metric)
                .tags(baseTags(provider, dialect, profile)
                        .and("cacheOutcome", required(outcome, "outcome").name()))
                .register(registry)
                .increment();
    }

    private static Tags outcomeTags(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error) {
        return baseTags(provider, dialect, profile)
                .and("outcome", required(outcome, "outcome").name())
                .and("errorCode", required(error, "error").name());
    }

    private static Tags baseTags(String provider, String dialect, String profile) {
        return Tags.of(
                "provider", required(provider, "provider"),
                "dialect", required(dialect, "dialect"),
                "profile", required(profile, "profile"));
    }

    private static <T> T required(T value, String name) {
        return Objects.requireNonNull(value, name);
    }
}
