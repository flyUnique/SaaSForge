package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OpenSandboxSandboxAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OpenSandboxSandboxAutoConfiguration.class))
            .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(SandboxProviderCredentialPort.class, () -> mock(SandboxProviderCredentialPort.class))
            .withBean(SandboxProviderCredentialDeriver.class, OpenSandboxSandboxAutoConfigurationTest::credentialDeriver)
            .withPropertyValues("saasforge.sandbox.opensandbox.enabled=true");

    @Test
    void enabledProviderRegistersCompleteSdkAndRuntimeChain() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(OpenSandboxSdkAdapter.class);
            assertThat(context).hasSingleBean(SandboxFunctionRuntimeClient.class);
            assertThat(context).hasSingleBean(OpenSandboxSandboxProvider.class);
            assertThat(context).hasSingleBean(SandboxProviderBinding.class);
            assertThat(context.getBean(SandboxProviderBinding.class).providerCode()).isEqualTo("opensandbox");
        });
    }

    @Test
    void disabledProviderRegistersNothing() {
        contextRunner.withPropertyValues("saasforge.sandbox.opensandbox.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(OpenSandboxSdkAdapter.class);
                    assertThat(context).doesNotHaveBean(OpenSandboxSandboxProvider.class);
                    assertThat(context).doesNotHaveBean(SandboxProviderBinding.class);
                });
    }

    @Test
    void enabledProviderDoesNotRequireMetadataHmacKey() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OpenSandboxSandboxAutoConfiguration.class))
                .withBean(SandboxProviderCredentialPort.class, () -> mock(SandboxProviderCredentialPort.class))
                .withBean(SandboxProviderCredentialDeriver.class,
                        OpenSandboxSandboxAutoConfigurationTest::credentialDeriver)
                .withPropertyValues("saasforge.sandbox.opensandbox.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OpenSandboxSandboxProvider.class);
                });
    }

    @Test
    void noAuthProviderRegistersWithoutCredentialPort() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OpenSandboxSandboxAutoConfiguration.class))
                .withBean(SandboxProviderCredentialDeriver.class,
                        OpenSandboxSandboxAutoConfigurationTest::credentialDeriver)
                .withPropertyValues("saasforge.sandbox.opensandbox.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(OpenSandboxSdkAdapter.class);
                    assertThat(context).hasSingleBean(OpenSandboxSandboxProvider.class);
                });
    }

    private static SandboxProviderCredentialDeriver credentialDeriver() {
        return new SandboxProviderCredentialDeriver(
                Map.of("v1", "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8)),
                "v1");
    }
}
