package io.saasforge.sandbox.e2b;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class E2bEndpointResolverTest {

    @Test
    void resolvesOfficialControlAndEnvdBoundaries() {
        E2bEndpointResolver resolver = new E2bEndpointResolver(URI.create("https://api.e2b.dev"));

        assertThat(resolver.sandboxes()).isEqualTo(URI.create("https://api.e2b.dev/sandboxes"));
        assertThat(resolver.listV2()).isEqualTo(URI.create("https://api.e2b.dev/v2/sandboxes"));
        assertThat(resolver.connect("sandbox-1")).isEqualTo(URI.create("https://api.e2b.dev/sandboxes/sandbox-1/connect"));
        assertThat(resolver.metrics("sandbox-1")).isEqualTo(URI.create("https://api.e2b.dev/sandboxes/sandbox-1/metrics"));
        assertThat(resolver.envd("sandbox-1", "example.e2b.dev", "/health"))
                .isEqualTo(URI.create("https://49983-sandbox-1.example.e2b.dev/health"));
        assertThat(resolver.traffic("sandbox-1", "example.e2b.dev", 8080, "/ready"))
                .isEqualTo(URI.create("https://8080-sandbox-1.example.e2b.dev/ready"));
    }

    @Test
    void rejectsUnsafeSegmentsAndPaths() {
        E2bEndpointResolver resolver = new E2bEndpointResolver(URI.create("https://api.e2b.dev"));

        assertThatThrownBy(() -> resolver.sandbox("../bad")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.envd("sandbox-1", "example.e2b.dev", "health"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.envd("sandbox-1", "bad_domain", "/health"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolver.traffic("sandbox-1", "example.e2b.dev", 0, "/"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
