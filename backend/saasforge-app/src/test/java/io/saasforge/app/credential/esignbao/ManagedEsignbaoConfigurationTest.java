package io.saasforge.app.credential.esignbao;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoHttpClient;
import io.saasforge.esign.autoconfigure.EsignProviderAutoConfiguration;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class ManagedEsignbaoConfigurationTest {
    private final CredentialAdoptionReadiness readiness = mock(CredentialAdoptionReadiness.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EsignProviderAutoConfiguration.class))
            .withUserConfiguration(ManagedEsignbaoConfiguration.class, EsignbaoReceiptMaintenanceConfiguration.class)
            .withBean(CredentialAdoptionReadiness.class, () -> readiness)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(ContractInstallationPreviewRepository.class, () -> mock(ContractInstallationPreviewRepository.class))
            .withBean(ContractInstallationPreviewExecutionAccessPort.class, () -> mock(ContractInstallationPreviewExecutionAccessPort.class))
            .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
            .withBean(CredentialCipherPort.class, () -> mock(CredentialCipherPort.class))
            .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
            .withBean(CredentialBindingService.class, () -> mock(CredentialBindingService.class))
            .withBean(CredentialUnitOfWork.class, () -> mock(CredentialUnitOfWork.class))
            .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
            .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withBean(Clock.class, Clock::systemUTC)
            .withPropertyValues("saasforge.esign.provider=esignbao", "saasforge.esign.esignbao.credential-mode=managed");

    @Test
    void managedModeAssemblesEachOwnedSpiWithoutLegacySecretClient() {
        context.run(application -> {
            assertThat(application).hasSingleBean(EsignProviderPort.class).hasSingleBean(EsignDocumentProviderPort.class)
                    .doesNotHaveBean(EsignbaoHttpClient.class)
                    .hasSingleBean(io.saasforge.credential.port.CredentialKeyReferencePort.class)
                    .hasSingleBean(EsignbaoReceiptRetentionContributor.class);
            assertThat(application.getBean(EsignProviderPort.class)).isInstanceOf(EsignProviderPort.ExecutionBound.class);
            assertThat(application.getBean(EsignDocumentProviderPort.class)).isInstanceOf(EsignDocumentProviderPort.ExecutionBound.class);
        });
    }

    @Test
    void missingReceiptStopsManagedAssemblyBeforeConstructingTheProvider() {
        doThrow(new IllegalStateException("CREDENTIAL_ADOPTION_MISSING")).when(readiness).requireReady(
                ManagedEsignbaoConfiguration.BATCH, ManagedEsignbaoConfiguration.STAGE, false);
        context.run(application -> {
            assertThat(application).hasFailed();
            assertThat(application.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_ADOPTION_MISSING");
        });
    }

    @Test
    void installedCustomSigningSpiDoesNotReplaceTheManagedDocumentSpi() {
        EsignProviderPort custom = mock(EsignProviderPort.class);
        context.withBean(EsignProviderPort.class, () -> custom).run(application -> {
            assertThat(application).hasSingleBean(EsignProviderPort.class).hasSingleBean(EsignDocumentProviderPort.class);
            assertThat(application.getBean(EsignProviderPort.class)).isSameAs(custom);
            assertThat(application.getBean(EsignDocumentProviderPort.class)).isInstanceOf(EsignDocumentProviderPort.ExecutionBound.class);
        });
    }
}
