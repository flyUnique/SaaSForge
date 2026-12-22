package io.saasforge.file.autoconfigure;

import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.file.application.RandomFileCodeGenerator;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.file.port.ObjectStoragePort;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FileRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withBean(FileRepository.class, () -> mock(FileRepository.class))
            .withBean(ObjectStoragePort.class, () -> mock(ObjectStoragePort.class))
            .withBean(io.saasforge.security.AppContextResolver.class, () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "Test App", 1L))
            .withConfiguration(AutoConfigurations.of(FileRuntimeAutoConfiguration.class));

    @Test
    void assemblesFileLifecycleWithoutCentralAudit() {
        contextRunner
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(FileApplicationService.class)
                        .hasSingleBean(InternalProcessingBindingService.class));
    }

    @Test
    void configuresFileApplicationServiceWithoutProcessingServiceUntilTransactionManagerExists() {
        fileContextRunner().run(context -> {
            assertThat(context)
                    .hasSingleBean(FileCodeGenerator.class)
                    .hasSingleBean(InternalArtifactBindingPolicyRegistry.class)
                    .hasSingleBean(FileApplicationService.class)
                    .doesNotHaveBean(InternalProcessingBindingService.class)
                    .doesNotHaveBean(TemporaryFileLifecycleApplicationService.class)
                    .getBean(FileCodeGenerator.class)
                    .isInstanceOf(RandomFileCodeGenerator.class);
        });
    }

    @Test
    void doesNotConfigureProcessingBindingServiceWithoutRepository() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileRuntimeAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(InternalProcessingBindingService.class));
    }

    @Test
    void configuresTemporaryLifecycleOnlyWhenTransactionManagerExists() {
        fileContextRunner()
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(FileApplicationService.class)
                        .hasSingleBean(TemporaryFileLifecycleApplicationService.class));
    }

    @Test
    void configuresInternalUploadCleanupOnlyWhenCleanupRepositoryAndTransactionManagerExist() {
        fileContextRunner()
                .withBean(InternalFileUploadCleanupRepository.class, () -> mock(InternalFileUploadCleanupRepository.class))
                .run(context -> assertThat(context)
                        .doesNotHaveBean(InternalFileUploadRetentionContributor.class)
                        .doesNotHaveBean(InternalArtifactApplicationService.class));

        fileContextRunner()
                .withBean(InternalFileUploadCleanupRepository.class, () -> mock(InternalFileUploadCleanupRepository.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(InternalFileUploadRetentionContributor.class)
                        .hasSingleBean(InternalArtifactBindingPolicyRegistry.class)
                        .hasSingleBean(InternalArtifactApplicationService.class));
    }

    @Test
    void durableDeletionCleanupIsRegisteredWithFilePersistenceAndTransactions() {
        fileContextRunner()
                .withBean(io.saasforge.file.port.FileObjectDeletionRepository.class, () -> mock(io.saasforge.file.port.FileObjectDeletionRepository.class))
                .withBean(io.saasforge.retention.port.RetentionPhysicalCleanupGuard.class, () -> mock(io.saasforge.retention.port.RetentionPhysicalCleanupGuard.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).hasSingleBean(io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor.class));
    }

    @Test
    void customTemporaryLifecycleServiceWins() {
        TemporaryFileLifecycleApplicationService custom = mock(TemporaryFileLifecycleApplicationService.class);

        fileContextRunner()
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(TemporaryFileLifecycleApplicationService.class, () -> custom)
                .run(context -> assertThat(context)
                        .hasSingleBean(TemporaryFileLifecycleApplicationService.class)
                        .getBean(TemporaryFileLifecycleApplicationService.class)
                        .isSameAs(custom));
    }

    @Test
    void doesNotInstantiateEventPublisherWhileCreatingFileApplicationService() {
        contextRunner
                .withUserConfiguration(LazyEventPublisherConfiguration.class)
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context)
                            .hasSingleBean(FileApplicationService.class);
                });
    }

    @Test
    void ignoresUnrelatedEventPublisherCandidates() {
        contextRunner.withUserConfiguration(MultipleLazyEventPublisherConfiguration.class)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(FileApplicationService.class));
    }

    private ApplicationContextRunner fileContextRunner() {
        return contextRunner;
    }

    @Configuration(proxyBeanMethods = false)
    static class LazyEventPublisherConfiguration {

        @Bean
        @Lazy
        EventPublisher eventPublisher() {
            throw new IllegalStateException("EventPublisher should not be created during file runtime startup");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RecordingLazyEventPublisherConfiguration {

        @Bean
        @Lazy
        EventPublisher eventPublisher() {
            return mock(EventPublisher.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MultipleLazyEventPublisherConfiguration {

        @Bean
        @Lazy
        EventPublisher firstEventPublisher() {
            throw new IllegalStateException("first publisher should not be instantiated");
        }

        @Bean
        @Lazy
        EventPublisher secondEventPublisher() {
            throw new IllegalStateException("second publisher should not be instantiated");
        }
    }
}
