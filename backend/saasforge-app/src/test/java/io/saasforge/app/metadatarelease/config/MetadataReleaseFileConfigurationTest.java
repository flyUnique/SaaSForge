package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.ReleaseAttachmentLimits;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentStoragePort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataReleaseFileConfigurationTest {
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataReleaseFileConfiguration.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(ReleaseAttachmentRepository.class, () -> mock(ReleaseAttachmentRepository.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(Clock.class, Clock::systemUTC);
    }
    @Test void wiresMechanismsWithEmptyOwnedSourceRegistryWithoutSelfConditionalBeanOrdering() {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ReleaseAttachmentService.class)
                    .hasSingleBean(ReleaseAttachmentContentPort.class).hasSingleBean(ReleaseAttachmentStoragePort.class)
                    .hasSingleBean(ReleaseAttachmentFileMutationGuard.class);
            assertThat(context.getBean(ReleaseAttachmentLimits.class)).isEqualTo(ReleaseAttachmentLimits.defaults());
            assertThat(context.getBean(MetadataReleaseProperties.class).getMaxBundleBytes()).isEqualTo(16 * 1024 * 1024);
        });
    }
    @Test void absentNativeFileRepositoryDoesNotAdvertiseFileTransfer() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataReleaseFileConfiguration.class)).run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(ReleaseAttachmentStoragePort.class).doesNotHaveBean(ReleaseAttachmentService.class));
    }
    @Test void deploymentCanOnlyTightenPackageAndManifestCeilings() {
        runner().withPropertyValues("saasforge.metadata-release.max-attachments=65").run(context -> assertThat(context).hasFailed());
        runner().withPropertyValues("saasforge.metadata-release.max-bundle-bytes=16777217").run(context -> assertThat(context).hasFailed());
        runner().withPropertyValues("saasforge.metadata-release.max-attachments=8", "saasforge.metadata-release.max-attachment-total-bytes=1024")
                .run(context -> { assertThat(context).hasNotFailed(); assertThat(context.getBean(ReleaseAttachmentLimits.class).maxAttachments()).isEqualTo(8); });
    }
}
