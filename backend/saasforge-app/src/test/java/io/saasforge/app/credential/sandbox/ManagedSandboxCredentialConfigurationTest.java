package io.saasforge.app.credential.sandbox;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.sandbox.application.config.SandboxRouteCredentialMaintenance;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ManagedSandboxCredentialConfigurationTest {
    @Test
    void applicationAssemblyRegistersOneManagedPortAndReplacesNamedControlReferenceFallback() {
        var readiness = mock(CredentialAdoptionReadiness.class);
        new ApplicationContextRunner()
                .withUserConfiguration(ManagedSandboxCredentialConfiguration.class)
                .withPropertyValues("saasforge.sandbox.enabled=true",
                        "saasforge.sandbox.provider-credentials.references.old-e2b.env-variable-name=E2B_TEST_ONLY",
                        "saasforge.sandbox.provider-credentials.references.old-e2b.scope=GLOBAL",
                        "saasforge.sandbox.provider-credentials.references.old-e2b.provider-code=e2b",
                        "saasforge.sandbox.provider-credentials.references.old-e2b.purpose=e2b-control",
                        "saasforge.sandbox.provider-credentials.references.fc.env-variable-name=FC_TEST_ONLY",
                        "saasforge.sandbox.provider-credentials.references.fc.scope=APP",
                        "saasforge.sandbox.provider-credentials.references.fc.source-app-id=2",
                        "saasforge.sandbox.provider-credentials.references.fc.provider-code=cloud-function",
                        "saasforge.sandbox.provider-credentials.references.fc.purpose=cloud-function-runtime-invocation")
                .withBean(CredentialAdoptionReadiness.class, () -> readiness)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
                .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
                .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
                .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
                .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SandboxProviderCredentialPort.class)
                            .hasSingleBean(ScopedCredentialConsumerPort.class)
                            .hasSingleBean(SandboxRouteCredentialMaintenance.class);
                    var port = context.getBean(SandboxProviderCredentialPort.class);
                    assertThat(port).isInstanceOf(ManagedSandboxControlCredentials.class);
                    assertThatThrownBy(() -> port.use(new SandboxRuntimeScope(1L, 2L), "e2b",
                            new SandboxProviderCredentialReference("old-e2b"), "e2b-control", bytes -> null))
                            .hasMessageContaining("SANDBOX_CONTROL_CREDENTIAL_ACCESS_DENIED");
                    assertThatThrownBy(() -> port.use(new SandboxRuntimeScope(1L, 2L), "cloud-function",
                            new SandboxProviderCredentialReference("fc"), "cloud-function-runtime-invocation", bytes -> null))
                            .hasMessageContaining("SANDBOX_CONTROL_CREDENTIAL_ACCESS_DENIED");
                    verify(readiness).requireReady(SandboxControlRoutes.TYPE, SandboxControlRoutes.STAGE, false);
                });
    }

    @Test
    void cloudFunctionRegistersIndependentOwnedCredentialsAndStartupGate() {
        var readiness = mock(CredentialAdoptionReadiness.class);
        new ApplicationContextRunner().withUserConfiguration(ManagedSandboxCredentialConfiguration.class)
                .withConfiguration(AutoConfigurations.of(
                        io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration.class,
                        io.saasforge.managedfunction.autoconfigure.ManagedFunctionSessionAutoConfiguration.class))
                .withPropertyValues("saasforge.sandbox.enabled=true", "saasforge.sandbox.cloud-function.enabled=true",
                        "saasforge.managed-function.bootstrap-from-config=false")
                .withBean(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class,
                        () -> mock(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class))
                .withBean(CredentialAdoptionReadiness.class, () -> readiness)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
                .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
                .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
                .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
                .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(io.saasforge.sandbox.cloudfunction.CloudFunctionCredentials.class)
                            .hasSingleBean(io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionController.class);
                    verify(readiness).requireReady(CloudFunctionCredentialSlots.TYPE, CloudFunctionCredentialSlots.STAGE, false);
                });
    }
}
