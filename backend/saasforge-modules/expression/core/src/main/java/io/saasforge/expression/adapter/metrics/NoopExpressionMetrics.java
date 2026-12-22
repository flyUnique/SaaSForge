package io.saasforge.expression.adapter.metrics;

import io.saasforge.expression.port.ExpressionMetrics;

import java.time.Duration;

public final class NoopExpressionMetrics implements ExpressionMetrics {
    @Override
    public void compile(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration) {
    }

    @Override
    public void evaluate(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration) {
    }

    @Override
    public void rejected(
            String provider,
            String dialect,
            String profile,
            Phase phase,
            Error error) {
    }

    @Override
    public void cacheRequest(
            String provider,
            String dialect,
            String profile,
            CacheOutcome outcome) {
    }

    @Override
    public void cacheEviction(
            String provider,
            String dialect,
            String profile,
            EvictionOutcome outcome) {
    }
}
