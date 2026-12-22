package io.saasforge.expression.aviator.adapter.metrics;

import io.saasforge.expression.port.ExpressionMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerExpressionMetricsTest {

    @Test
    void recordsOnlyApprovedLowCardinalityTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ExpressionMetrics metrics = new MicrometerExpressionMetrics(registry);

        metrics.compile("AVIATOR", "SAFE_V1", "AVIATOR_SAFE_V1", ExpressionMetrics.Outcome.SUCCESS,
                ExpressionMetrics.Error.NONE, Duration.ofMillis(3));
        metrics.cacheRequest("AVIATOR", "SAFE_V1", "AVIATOR_SAFE_V1",
                ExpressionMetrics.CacheOutcome.HIT);

        assertThat(registry.getMeters()).extracting(meter -> meter.getId().getName())
                .contains("saasforge.expression.compile.total",
                        "saasforge.expression.compile.duration",
                        "saasforge.expression.cache.requests");
        assertThat(registry.getMeters())
                .allSatisfy(meter -> assertThat(meter.getId().getTags())
                        .allSatisfy(tag -> assertThat(tag.getKey()).isIn(
                                "provider", "dialect", "profile", "phase",
                                "outcome", "errorCode", "cacheOutcome")));
    }
}
