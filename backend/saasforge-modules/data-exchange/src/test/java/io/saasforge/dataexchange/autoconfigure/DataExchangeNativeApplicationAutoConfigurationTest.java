package io.saasforge.dataexchange.autoconfigure;

import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class DataExchangeNativeApplicationAutoConfigurationTest {
    private final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataExchangeNativeApplicationAutoConfiguration.class,
                    DataExchangeInstallationFinalizerAutoConfiguration.class, DataExchangeInstallationPreparationAutoConfiguration.class))

            .withBean(ExchangeQueryRepository.class,()->mock(ExchangeQueryRepository.class))
            .withBean(QueryVersionBindingRepository.class,()->mock(QueryVersionBindingRepository.class))
            .withBean(DataSourceConfigurationRevisionService.class,()->mock(DataSourceConfigurationRevisionService.class))
            .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class))
            .withBean(Clock.class,Clock::systemUTC);

    @Test void preparationUsesDatabaseClockWithoutHostClockBean() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataExchangeInstallationPreparationAutoConfiguration.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class))
                .withBean(ExchangeQueryRepository.class, () -> mock(ExchangeQueryRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator.class))
                .withBean(io.saasforge.dataexchange.application.importing.ImportHandlerRegistry.class,
                        () -> new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(java.util.List.of()))
                .withBean(ExchangeInstallationCandidateRepository.class,
                        () -> mock(ExchangeInstallationCandidateRepository.class))
                .withBean(DataSourceConfigurationRevisionService.class,
                        () -> mock(DataSourceConfigurationRevisionService.class))
                .withBean(io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.class,
                        () -> mock(io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeSecretCipher.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeSecretCipher.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService.class)
                        .doesNotHaveBean(Clock.class));
    }
    @Test void threeTypeReviewRequiresTheSharedFreshAuthorityAndOwnedCandidatePort() {
        runner.withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationApprovalService.class);
                    verifyNoInteractions(context.getBean(ExchangeInstallationCandidateRepository.class), context.getBean(MetadataOwnerAuthorizationPort.class));
                });
        runner.withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationApprovalService.class));
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationApprovalService.class));
    }

    @Test void completeTargetValidationRequiresEveryExternalMechanismAndTheTransactionBoundary() {
        var validationRunner = runner
                .withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateRepository.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester.class))
                .withBean(io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory.class,
                        () -> mock(io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory.class))
                .withBean(io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer.class,
                        () -> mock(io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer.class))
                .withBean(io.saasforge.dataexchange.application.port.SqlSafetyValidator.class,
                        () -> mock(io.saasforge.dataexchange.application.port.SqlSafetyValidator.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator.class))
                .withBean(io.saasforge.dataexchange.application.importing.ImportHandlerRegistry.class,
                        () -> new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(java.util.List.of()));
        validationRunner.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.class)
                .doesNotHaveBean(io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.class));
        validationRunner.withBean(io.saasforge.dataexchange.application.port.ExchangeFilePort.class,
                () -> mock(io.saasforge.dataexchange.application.port.ExchangeFilePort.class))
                .withBean(io.saasforge.dataexchange.application.port.ExchangeSecretCipher.class,
                        () -> mock(io.saasforge.dataexchange.application.port.ExchangeSecretCipher.class)).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.class)
                    .hasSingleBean(io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.class)
                    .hasSingleBean(io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService.class);
            verifyNoInteractions(context.getBean(ExchangeInstallationCandidateRepository.class),
                    context.getBean(PlatformTransactionManager.class), context.getBean(io.saasforge.dataexchange.application.port.ExchangeFilePort.class));
        });
    }

    @Test void disabledModuleDoesNotAdvertiseNativePublication() {
        runner.withBean(ExchangeInstallationCandidateRepository.class,()->mock(ExchangeInstallationCandidateRepository.class))

                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationApprovalService.class));
    }
}
