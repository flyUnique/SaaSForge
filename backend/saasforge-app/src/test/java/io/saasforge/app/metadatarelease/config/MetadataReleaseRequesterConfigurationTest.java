package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.SessionValidatedPreparationExecutionAdapter;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.autoconfigure.ContractInstallationPreviewProofPersistenceAutoConfiguration;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.InstallationAccessResolver;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.AppContextResolver;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataReleaseRequesterConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MetadataReleaseRequesterConfiguration.class))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
            .withBean(IamAccessRepository.class, () -> mock(IamAccessRepository.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void registersResolverAndComposedFenceWithoutSameConfigurationConditionalBeanDependency() {
        runner.withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(InstallationAccessResolver.class)
                    .hasSingleBean(PreparationExecutionPort.class)
                    .hasSingleBean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class)
                    .hasSingleBean(io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort.class);
            assertThat(context.getBean(PreparationExecutionPort.class))
                    .isInstanceOf(SessionValidatedPreparationExecutionAdapter.class);
        });
    }

    @Test
    void cannotRegisterRequesterAuthorizationWithoutTheActualSessionService() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(InstallationAccessResolver.class)
                .doesNotHaveBean(PreparationExecutionPort.class));
    }

    @Test
    void previewProofIsComposedAfterTheCurrentRequesterAuthority() {
        var nativeRunner = runner.withConfiguration(AutoConfigurations.of(ContractInstallationPreviewProofPersistenceAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(ContractTemplateInstallationService.class, () -> mock(ContractTemplateInstallationService.class))
                .withBean(ContractTemplateInstallationRepository.class, () -> mock(ContractTemplateInstallationRepository.class))
                .withBean(ContractInstallationPreviewRepository.class, () -> mock(ContractInstallationPreviewRepository.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
        nativeRunner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ContractInstallationPreviewProofRepository.class));
        nativeRunner.withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ContractInstallationPreviewProofRepository.class));
    }
}
