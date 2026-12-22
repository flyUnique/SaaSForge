package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

class CloudFunctionSandboxAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CloudFunctionSandboxAutoConfiguration.class));

    @Test
    void registersV2ProviderOnlyWhenExplicitlyEnabledWithAllExternalDependencies() {
        enabled(contextRunner)
                .withBean(ManagedFunctionRouteBindingService.class,
                        () -> mock(ManagedFunctionRouteBindingService.class))
                .withBean(ManagedFunctionBoundInvocationService.class,
                        () -> mock(ManagedFunctionBoundInvocationService.class))
                .withBean(ManagedFunctionSessionControllerRegistry.class,
                        () -> new ManagedFunctionSessionControllerRegistry(List.of()))
                .withBean(SandboxProviderCredentialPort.class, () -> mock(SandboxProviderCredentialPort.class))
                .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(CloudFunctionSandboxProvider.class);
                    assertThat(context).hasSingleBean(SandboxProviderBinding.class);
                    assertThat(context).hasSingleBean(SandboxFunctionRuntimeClient.class);
                    var definition = context.getBean(io.saasforge.managedfunction.port.FunctionDefinitionProvider.class)
                            .definitions().getFirst();
                    assertThat(definition.functionCode()).isEqualTo("sandbox.protocol.dispatch");

                    SandboxProviderBinding binding = context.getBean(SandboxProviderBinding.class);
                    CloudFunctionSandboxProvider provider = context.getBean(CloudFunctionSandboxProvider.class);
                    assertThat(binding.providerCode()).isEqualTo("cloud-function");
                    assertThat(binding.protocolVersion()).isEqualTo("saasforge-cloud-function-v3");
                    assertThat(binding.provider()).isSameAs(provider);
                    assertThatCode(() -> SandboxProviderRegistry.from(List.of(binding))).doesNotThrowAnyException();
                });
    }

    @Test
    void enabledDefinitionDoesNotMakeMissingControlPlaneDependenciesFatal() {
        enabled(contextRunner).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(CloudFunctionSandboxProvider.class);
            assertThat(context).doesNotHaveBean(SandboxProviderBinding.class);
            assertThat(context).hasSingleBean(SandboxFunctionRuntimeClient.class);
        });
    }

    @Test
    void providerIsDisabledByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(CloudFunctionSandboxProvider.class);
            assertThat(context).doesNotHaveBean(SandboxProviderBinding.class);
        });
    }

    private static ApplicationContextRunner enabled(ApplicationContextRunner runner) {
        return runner.withPropertyValues("saasforge.sandbox.cloud-function.enabled=true");
    }
}
