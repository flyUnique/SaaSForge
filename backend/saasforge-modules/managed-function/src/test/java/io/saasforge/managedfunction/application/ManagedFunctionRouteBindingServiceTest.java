package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.adapter.binding.DefaultManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionRouteBindingServiceTest {

    private final RecordingRouteSource routeSource = new RecordingRouteSource();
    private final DefaultManagedFunctionRouteBindingService bindingService =
            new DefaultManagedFunctionRouteBindingService(
                    routeSource,
                    new ManagedFunctionRouteSelector(),
                    Optional.empty()
            );

    @Test
    void bindsAppScopedRouteWithoutDefaultAppFallback() {
        routeSource.targets = List.of(target("a", 1));

        ManagedFunctionRouteBinding binding = bindingService.bind(
                ManagedFunctionRouteReference.app(42L),
                "sandbox.cloud-function",
                "operation-1"
        );

        assertThat(routeSource.requestedAppIds).containsExactly(42L);
        assertThat(binding.routeReference()).isEqualTo(ManagedFunctionRouteReference.app(42L));
        assertThat(binding.functionCode()).isEqualTo("sandbox.cloud-function");
        assertThat(binding.affinityKey()).isEqualTo("operation-1");
        assertThat(binding.target().code()).isEqualTo("a");
        assertThat(binding.bindingDigest()).isNotBlank();
    }

    @Test
    void globalBindingRequiresDedicatedGlobalSource() {
        assertThatThrownBy(() -> bindingService.bind(
                ManagedFunctionRouteReference.global(),
                "sandbox.cloud-function",
                "operation-1"
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GLOBAL managed function route source is not configured");

        assertThat(routeSource.requestedAppIds).isEmpty();
    }

    @Test
    void bindingDigestChangesWhenPinnedTargetChanges() {
        routeSource.targets = List.of(target("a", 1));
        ManagedFunctionRouteBinding first = bindingService.bind(
                ManagedFunctionRouteReference.app(42L),
                "sandbox.cloud-function",
                "same-affinity"
        );

        routeSource.targets = List.of(target("b", 1));
        ManagedFunctionRouteBinding second = bindingService.bind(
                ManagedFunctionRouteReference.app(42L),
                "sandbox.cloud-function",
                "same-affinity"
        );

        assertThat(first.target().code()).isEqualTo("a");
        assertThat(second.target().code()).isEqualTo("b");
        assertThat(first.bindingDigest()).isNotEqualTo(second.bindingDigest());
    }

    private static ManagedFunctionTargetSnapshot target(String code, int weight) {
        return new ManagedFunctionTargetSnapshot(
                code,
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC,
                weight,
                true,
                null,
                null,
                null,
                null,
                URI.create("https://" + code + ".example.test/invoke"),
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30),
                "routes-v1"
        );
    }

    private static final class RecordingRouteSource implements ManagedFunctionRouteSource {

        private List<ManagedFunctionTargetSnapshot> targets = List.of();
        private List<Long> requestedAppIds = List.of();

        @Override
        public List<ManagedFunctionTargetSnapshot> targetSnapshots(long appId, String functionCode) {
            requestedAppIds = List.of(appId);
            return targets;
        }

        @Override
        public Optional<ManagedFunctionRouteView> find(long appId, String functionCode) {
            return Optional.empty();
        }

        @Override
        public List<ManagedFunctionRouteView> list(long appId) {
            return List.of();
        }
    }
}
