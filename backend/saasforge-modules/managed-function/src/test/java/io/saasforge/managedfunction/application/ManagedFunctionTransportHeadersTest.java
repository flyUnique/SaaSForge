package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionTransportHeadersTest {

    @Test
    void acceptsOnlyCanonicalTraceparentHeader() {
        ManagedFunctionTransportHeaders headers = ManagedFunctionTransportHeaders.ofTraceparent(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );

        assertThat(headers.traceparent()).contains(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );
        assertThat(headers.isEmpty()).isFalse();
    }

    @Test
    void rejectsBlankOrNonCanonicalTraceparentValues() {
        assertThat(ManagedFunctionTransportHeaders.empty().isEmpty()).isTrue();

        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.ofTraceparent(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traceparent");
        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.ofTraceparent(
                "00-4BF92F3577B34DA6A3CE929D0E0E4736-00f067aa0ba902b7-01"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traceparent");
        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.ofTraceparent("trace-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traceparent");
    }

    @Test
    void sessionAffinityIsBoundToThePublishedTargetAndRedacted() {
        ManagedFunctionTargetSnapshot target = headerTarget(
                "aliyun", URI.create("https://function.example.test/invoke"), "route-v1");
        ManagedFunctionTransportHeaders headers = ManagedFunctionTransportHeaders.empty()
                .withSessionAffinity(target, "opaque-session-value");

        assertThat(headers.sessionAffinityFor(target)).get()
                .satisfies(value -> {
                    assertThat(value.name()).isEqualTo("X-FC-Instance-Key");
                    assertThat(value.value()).isEqualTo("opaque-session-value");
                });
        assertThat(headers.toString()).doesNotContain("opaque-session-value");

        ManagedFunctionTargetSnapshot differentEndpoint = headerTarget(
                "aliyun", URI.create("https://other.example.test/invoke"), "route-v1");
        assertThatThrownBy(() -> headers.sessionAffinityFor(differentEndpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("target mismatch");
        assertThatThrownBy(() -> headers.sessionAffinityFor(headerTarget(
                "aliyun", target.endpoint(), "route-v2")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("target mismatch");
    }

    @Test
    void cookieSessionAffinityUsesTheCookieRequestHeader() {
        ManagedFunctionTargetSnapshot target = cookieTarget(
                "tencent", URI.create("https://function.example.test/invoke"), "route-v1");

        ManagedFunctionTransportHeaders headers = ManagedFunctionTransportHeaders.empty()
                .withSessionAffinity(target, "opaque_session_value");

        assertThat(headers.sessionAffinityFor(target)).get()
                .satisfies(value -> {
                    assertThat(value.name()).isEqualTo("Cookie");
                    assertThat(value.value()).isEqualTo("scf-session=opaque_session_value");
                });
        assertThat(headers.toString()).doesNotContain("opaque_session_value");
    }

    @Test
    void rejectsAffinityForNonSessionTargetAndUnsafeValues() {
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "generic", ManagedFunctionPlatform.GENERIC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, null, null, null, null,
                URI.create("https://function.example.test/invoke"), ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30), "route-v1");

        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.empty()
                .withSessionAffinity(target, "value"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.empty()
                .withSessionAffinity(headerTarget("aliyun", target.endpoint(), "route-v1"), "bad\r\nvalue"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ManagedFunctionTransportHeaders.empty()
                .withSessionAffinity(cookieTarget("tencent", target.endpoint(), "route-v1"), "bad;value"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RFC 6265");
    }

    private static ManagedFunctionTargetSnapshot headerTarget(String code, URI endpoint, String routeVersion) {
        return new ManagedFunctionTargetSnapshot(
                code, ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "aliyun-sandbox", "cn-hongkong", "sandbox", "prod",
                endpoint, ManagedFunctionSessionRouting.header("X-FC-Instance-Key"),
                Duration.ofSeconds(30), routeVersion);
    }

    private static ManagedFunctionTargetSnapshot cookieTarget(String code, URI endpoint, String routeVersion) {
        return new ManagedFunctionTargetSnapshot(
                code, ManagedFunctionPlatform.TENCENT_SCF, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "tencent-sandbox", "ap-hongkong", "sandbox", "prod",
                endpoint, ManagedFunctionSessionRouting.cookie("scf-session"),
                Duration.ofSeconds(30), routeVersion);
    }
}
