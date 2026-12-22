package io.saasforge.httpclient.core.model;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpEndpointProfileTest {

    private static final Instant NOW = Instant.parse("2026-07-22T03:00:00Z");

    @Test
    void createRequiresExplicitPathAndMethodAllowlists() {
        assertThatThrownBy(() -> profile(List.of(), Set.of("POST")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("allowedPathPatterns must not be empty");
        assertThatThrownBy(() -> profile(List.of("/jobs/*"), Set.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("allowedMethods must not be empty");
    }

    @Test
    void validateTargetAllowsOnlyConfiguredMethodPathAndHeaders() {
        HttpEndpointProfile profile = profile(List.of("/jobs/*"), Set.of("POST"));

        assertThatCode(() -> profile.validateTarget("/jobs/run", "post", Map.of("X-Request-Id", "abc")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> profile.validateTarget("/admin/run", "POST", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("path is not allowed");
        assertThatThrownBy(() -> profile.validateTarget("/jobs/run", "DELETE", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("method is not allowed");
        assertThatThrownBy(() -> profile.validateTarget("/jobs/run", "POST", Map.of("Authorization", "secret")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive header is not allowed");
    }

    @Test
    void resolveTargetUriRejectsAbsoluteOrNetworkPathEscapes() {
        HttpEndpointProfile profile = profile(List.of("*"), Set.of("POST"));

        assertThatCode(() -> profile.validateTarget("/jobs/run", "POST", Map.of()))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> profile.resolveTargetUri("https://evil.example/jobs/run"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("in-origin");
        assertThatThrownBy(() -> profile.resolveTargetUri("//evil.example/jobs/run"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("in-origin");
        assertThatThrownBy(() -> profile.resolveTargetUri("jobs/run"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("start with /");
    }

    @Test
    void createRejectsSensitivePayloadHeaderAllowlistAndPrivateNetworkBaseUrl() {
        assertThatThrownBy(() -> HttpEndpointProfile.create(
                1L,
                1L,
                2L,
                "callback",
                "Callback",
                URI.create("https://example.com"),
                List.of("/jobs/*"),
                Set.of("POST"),
                Set.of("Authorization"),
                false,
                HttpAuthType.NONE,
                null,
                Duration.ofSeconds(15),
                NOW, 7L
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive header is not allowed");

        assertThatThrownBy(() -> HttpEndpointProfile.create(
                1L,
                1L,
                2L,
                "callback",
                "Callback",
                URI.create("https://169.254.169.254"),
                List.of("/jobs/*"),
                Set.of("POST"),
                Set.of("X-Request-Id"),
                false,
                HttpAuthType.NONE,
                null,
                Duration.ofSeconds(15),
                NOW, 7L
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("private network");
    }

    private static HttpEndpointProfile profile(List<String> pathPatterns, Set<String> methods) {
        return HttpEndpointProfile.create(
                1L,
                1L,
                2L,
                "callback",
                "Callback",
                URI.create("https://example.com"),
                pathPatterns,
                methods,
                Set.of("X-Request-Id"),
                false,
                HttpAuthType.NONE,
                null,
                Duration.ofSeconds(15),
                NOW, 7L
        );
    }
}
