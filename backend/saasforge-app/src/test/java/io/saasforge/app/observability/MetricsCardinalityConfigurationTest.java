package io.saasforge.app.observability;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetricsCardinalityConfigurationTest {

    @Test
    void collapsesArbitraryHttpMethodsIntoOneBoundedTagValue() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(new MetricsCardinalityConfiguration().httpMethodTagCardinalityFilter());

        Timer.builder("http.server.requests").tag("method", "X-ARBITRARY-1").register(registry).record(() -> { });
        Timer.builder("http.server.requests").tag("method", "X-ARBITRARY-2").register(registry).record(() -> { });
        Timer.builder("http.server.requests").tag("method", "GET").register(registry).record(() -> { });

        assertThat(registry.find("http.server.requests").timers()).hasSize(2);
        assertThat(registry.find("http.server.requests").tag("method", "UNKNOWN").timer()).isNotNull();
        assertThat(registry.find("http.server.requests").tag("method", "GET").timer()).isNotNull();
    }
}
