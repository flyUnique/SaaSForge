package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class E2bSandboxAutoConfigurationTest {

    private final ApplicationContextRunner configured = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(E2bSandboxAutoConfiguration.class))
            .withBean(SandboxProviderCredentialPort.class, () -> mock(SandboxProviderCredentialPort.class))
            .withBean(SandboxPortLeaseAuthority.class, () -> mock(SandboxPortLeaseAuthority.class))
            .withPropertyValues("saasforge.sandbox.e2b.enabled=true");

    @Test
    void registersOfficialControlAndConnectAdapterWithCompleteProviderBinding() {
        configured.run(context -> {
            assertThat(context).hasSingleBean(E2bApiSdkAdapter.class);
            assertThat(context).hasSingleBean(E2bSandboxClient.class);
            assertThat(context).hasSingleBean(E2bSandboxProvider.class);
            assertThat(context).hasSingleBean(SandboxProviderBinding.class);

            SandboxProviderBinding binding = context.getBean(SandboxProviderBinding.class);
            E2bSandboxProvider provider = context.getBean(E2bSandboxProvider.class);
            assertThat(binding.providerCode()).isEqualTo("e2b");
            assertThat(binding.protocolVersion()).isEqualTo(E2bProtocolManifest.current().protocolVersion());
            assertThat(binding.provider()).isSameAs(provider);
            assertThat(binding.lifecycle()).isSameAs(provider);
            assertThat(binding.process()).isSameAs(provider);
            assertThat(binding.filesystem()).isSameAs(provider);
            assertThat(binding.network()).isSameAs(provider);
            assertThat(binding.snapshot()).isSameAs(provider);
            assertThat(provider.conformanceDeclaration().completeBaselineDeclared()).isTrue();
        });
    }

    @Test
    void enabledProviderWithoutSecretOrPortInfrastructureDoesNotPartiallyRegister() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(E2bSandboxAutoConfiguration.class))
                .withPropertyValues("saasforge.sandbox.e2b.enabled=true")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(E2bApiSdkAdapter.class);
                    assertThat(context).doesNotHaveBean(E2bSandboxProvider.class);
                    assertThat(context).doesNotHaveBean(SandboxProviderBinding.class);
                });
    }

    @Test
    void enabledProviderDoesNotRequireGlobalRouteValues() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(E2bSandboxAutoConfiguration.class))
                .withBean(SandboxProviderCredentialPort.class, () -> mock(SandboxProviderCredentialPort.class))
                .withBean(SandboxPortLeaseAuthority.class, () -> mock(SandboxPortLeaseAuthority.class))
                .withPropertyValues("saasforge.sandbox.e2b.enabled=true")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(E2bSandboxProvider.class));
    }

    @Test
    void protocolVersionMustMatchPinnedManifest() {
        configured
                .withPropertyValues("saasforge.sandbox.e2b.protocol-version=e2b-v1")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void providerIdentityCannotBeOverriddenByLegacyConfiguration() {
        configured
                .withPropertyValues("saasforge.sandbox.e2b.provider-code=legacy-e2b")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void disabledPropertyPreventsRegistration() {
        configured
                .withPropertyValues("saasforge.sandbox.e2b.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(E2bApiSdkAdapter.class);
                    assertThat(context).doesNotHaveBean(E2bSandboxProvider.class);
                    assertThat(context).doesNotHaveBean(SandboxProviderBinding.class);
                });
    }
}
