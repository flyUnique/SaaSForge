package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionEndpointValidator;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionRouteValidatorTest {

    private final ManagedFunctionEndpointValidator endpointValidator = endpoint -> {
        if ("http".equalsIgnoreCase(endpoint.getScheme())) {
            throw new IllegalArgumentException("managed function insecure HTTP is disabled");
        }
    };
    private final ManagedFunctionRouteValidator validator = new ManagedFunctionRouteValidator(endpointValidator);

    @Test
    void rejectsRouteWithoutEnabledPositiveWeightTarget() {
        List<ManagedFunctionRouteValidator.TargetDraft> targets = List.of(
                target("disabled", 1, false, URI.create("https://function.example.test/invoke")),
                target("zero-weight", 0, true, URI.create("https://function.example.test/invoke"))
        );

        assertThatThrownBy(() -> validator.validate("v1", targets))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("enabled positive-weight target");
    }

    @Test
    void rejectsDuplicateTargetCode() {
        List<ManagedFunctionRouteValidator.TargetDraft> targets = List.of(
                target("primary", 1, true, URI.create("https://one.example.test/invoke")),
                target("primary", 1, true, URI.create("https://two.example.test/invoke"))
        );

        assertThatThrownBy(() -> validator.validate("v1", targets))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate target code primary");
    }

    @Test
    void rejectsEndpointDisallowedByPolicy() {
        List<ManagedFunctionRouteValidator.TargetDraft> targets = List.of(
                target("primary", 1, true, URI.create("http://10.0.0.8/invoke"))
        );

        assertThatThrownBy(() -> validator.validate("v1", targets))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("insecure HTTP is disabled");
    }

    @Test
    void requiresExplicitPlatformAndSessionRouting() {
        ManagedFunctionRouteValidator.TargetDraft missingPlatform = new ManagedFunctionRouteValidator.TargetDraft(
                "primary", null, ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.SYNC, 1, true,
                null, null, null, null, URI.create("https://one.example.test/invoke"),
                ManagedFunctionSessionRouting.none(), Duration.ofSeconds(30));
        ManagedFunctionRouteValidator.TargetDraft missingRouting = new ManagedFunctionRouteValidator.TargetDraft(
                "primary", ManagedFunctionPlatform.GENERIC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, null, null, null, null,
                URI.create("https://one.example.test/invoke"), null, Duration.ofSeconds(30));

        assertThatThrownBy(() -> validator.validate("v1", List.of(missingPlatform)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("platform");
        assertThatThrownBy(() -> validator.validate("v1", List.of(missingRouting)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sessionRouting");
    }

    @Test
    void validatesCloudIdentityAndReservedSessionHeaders() {
        assertThatThrownBy(() -> new ManagedFunctionTargetSnapshot(
                "aliyun", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "profile", null, "sandbox", null,
                URI.create("https://one.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-FC-Instance-Key"), Duration.ofSeconds(30), "v1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("region");
        assertThatThrownBy(() -> ManagedFunctionSessionRouting.header("Authorization"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reserved");
        assertThatThrownBy(() -> ManagedFunctionSessionRouting.header("X-Forwarded-Session"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reserved");
        assertThatThrownBy(() -> ManagedFunctionSessionRouting.header("Bad Header"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RFC 9110");
        assertThatThrownBy(() -> ManagedFunctionSessionRouting.cookie("Bad Cookie"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RFC 6265");
    }

    private static ManagedFunctionRouteValidator.TargetDraft target(
            String code,
            int weight,
            boolean enabled,
            URI endpoint
    ) {
        return new ManagedFunctionRouteValidator.TargetDraft(
                code,
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC,
                weight,
                enabled,
                null,
                null,
                null,
                null,
                endpoint,
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30)
        );
    }
}
