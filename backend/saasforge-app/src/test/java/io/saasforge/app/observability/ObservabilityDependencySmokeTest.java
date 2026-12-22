package io.saasforge.app.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import io.opentelemetry.api.trace.Span;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;

import static org.assertj.core.api.Assertions.assertThat;

class ObservabilityDependencySmokeTest {

    @Test
    void observabilityTypesCompileFromApplicationClasspath() {
        assertThat(Span.current()).isNotNull();
        assertThat(MeterRegistry.class).isNotNull();
        assertThat(PrometheusMeterRegistry.class).isNotNull();
        assertThat(HealthEndpoint.class).isNotNull();
    }
}
