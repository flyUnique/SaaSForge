package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationReviewAdapter;
import io.saasforge.app.metadatarelease.config.ExchangeInstallationReviewConfiguration;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReviewQueryService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ExchangeInstallationReviewConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ExchangeInstallationReviewConfiguration.class));

    @Test
    void registersTheCompleteOwnedQueryAndApprovalAdapterWithoutIo() {
        runner.withBean(ExchangeInstallationCandidateRepository.class, () -> mock(ExchangeInstallationCandidateRepository.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(ExchangeInstallationApprovalService.class, () -> mock(ExchangeInstallationApprovalService.class))
                .withBean(ReleaseInstallationRepository.class, () -> mock(ReleaseInstallationRepository.class))
                .withBean(InstallationMaterialRepository.class, () -> mock(InstallationMaterialRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ExchangeInstallationReviewQueryService.class)
                            .hasSingleBean(ExchangeInstallationReviewAdapter.class);
                    verifyNoInteractions(context.getBean(ExchangeInstallationCandidateRepository.class), context.getBean(MetadataOwnerAuthorizationPort.class),
                            context.getBean(ExchangeInstallationApprovalService.class), context.getBean(ReleaseInstallationRepository.class), context.getBean(InstallationMaterialRepository.class));
                });
    }

    @Test
    void missingOwnedApprovalPreventsRegistrationOfAPartialCapability() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ExchangeInstallationReviewAdapter.class)
                .doesNotHaveBean(ExchangeInstallationReviewQueryService.class));
    }
}
