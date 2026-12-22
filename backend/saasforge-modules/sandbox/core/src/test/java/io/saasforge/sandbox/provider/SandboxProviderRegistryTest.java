package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;
import io.saasforge.sandbox.conformance.FakeSandboxProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxProviderRegistryTest {

    @Test
    void requiresExactProviderAndProtocol() {
        SandboxProviderBinding binding = FakeSandboxProvider.completeBinding("fake-sandbox", "v1");
        SandboxProviderRegistry registry = SandboxProviderRegistry.from(List.of(binding));

        assertThat(registry.require("fake-sandbox", "v1")).isSameAs(binding);
        assertThatThrownBy(() -> registry.require("fake-sandbox", "v2"))
                .isInstanceOf(SandboxProviderUnavailableException.class);
    }

    @Test
    void rejectsDuplicateProviderCodes() {
        SandboxProviderBinding binding = FakeSandboxProvider.completeBinding("fake-sandbox", "v1");

        assertThatThrownBy(() -> SandboxProviderRegistry.from(List.of(binding, binding)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate provider code");
    }

    @Test
    void rejectsIncompleteBaselineDeclarations() {
        SandboxProviderBinding binding = FakeSandboxProvider.incompleteBinding("incomplete-sandbox", "v1");

        assertThatThrownBy(() -> SandboxProviderRegistry.from(List.of(binding)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("minimum sandbox runtime baseline");
    }

    @Test
    void listsRegisteredProvidersWithoutClaimingRuntimeHealth() {
        SandboxProviderBinding binding = FakeSandboxProvider.completeBinding("fake-sandbox", "v1");
        SandboxProviderRegistry registry = SandboxProviderRegistry.from(List.of(binding));

        assertThat(registry.listRegistered())
                .extracting(SandboxProviderBinding::providerCode)
                .containsExactly("fake-sandbox");
    }
}
