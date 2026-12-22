package io.saasforge.retention.adapter.metrics;

import io.saasforge.retention.core.RetentionAction;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

public final class MicrometerDataRetentionMetrics implements DataRetentionMetrics {

    private static final Set<String> ROW_OUTCOMES = Set.of("applied", "dry_run", "failed");
    private static final Set<String> RUN_OUTCOMES = Set.of("success", "partial_failure", "failed", "truncated");
    private static final Set<String> BLOCK_REASONS = Set.of("reference", "foreign_key", "unknown");

    private final MeterRegistry registry;

    public MicrometerDataRetentionMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void recordRows(String target, RetentionAction action, String outcome, long count) {
        if (count <= 0) {
            return;
        }
        Counter.builder("saasforge.data.retention.rows")
                .tag("target", requireTarget(target))
                .tag("action", Objects.requireNonNull(action, "action must not be null").name().toLowerCase())
                .tag("outcome", bounded(outcome, ROW_OUTCOMES))
                .register(registry)
                .increment(count);
    }

    @Override
    public void recordBatchDuration(String target, RetentionAction action, Duration duration) {
        Timer.builder("saasforge.data.retention.batch.duration")
                .tag("target", requireTarget(target))
                .tag("action", Objects.requireNonNull(action, "action must not be null").name().toLowerCase())
                .register(registry)
                .record(Objects.requireNonNull(duration, "duration must not be null"));
    }

    @Override
    public void recordRun(String outcome, boolean dryRun) {
        Counter.builder("saasforge.data.retention.runs")
                .tag("outcome", bounded(outcome, RUN_OUTCOMES))
                .tag("dry_run", Boolean.toString(dryRun))
                .register(registry)
                .increment();
    }

    @Override
    public void recordHeld(String target, long count) {
        increment("saasforge.data.retention.held", requireTarget(target), "target", count);
    }

    @Override
    public void recordBlocked(String target, String reason, long count) {
        if (count <= 0) {
            return;
        }
        Counter.builder("saasforge.data.retention.blocked")
                .tag("target", requireTarget(target))
                .tag("reason", bounded(reason, BLOCK_REASONS))
                .register(registry)
                .increment(count);
    }

    private void increment(String name, String tagValue, String tagName, long count) {
        if (count <= 0) {
            return;
        }
        Counter.builder(name).tag(tagName, tagValue).register(registry).increment(count);
    }

    private static String requireTarget(String target) {
        if (target == null || target.isBlank()) {
            throw new IllegalArgumentException("target must not be blank");
        }
        return target;
    }

    private static String bounded(String value, Set<String> allowed) {
        return allowed.contains(value) ? value : "unknown";
    }
}
