package io.saasforge.file.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.application.InternalProcessingBindingService;
import io.saasforge.file.application.RandomFileCodeGenerator;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.InternalArtifactBindingPolicy;
import io.saasforge.file.port.ObjectStoragePort;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
@AutoConfiguration(after = {
        FilePersistenceAutoConfiguration.class,
        FileStorageAutoConfiguration.class
}, afterName = {"org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "io.saasforge.retention.autoconfigure.DataRetentionPhysicalCleanupAutoConfiguration"})
@EnableConfigurationProperties(FileProperties.class)
public class FileRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(FileCodeGenerator.class)
    public FileCodeGenerator fileCodeGenerator() {
        return new RandomFileCodeGenerator();
    }

    @Bean
    @ConditionalOnMissingBean(InternalArtifactBindingPolicyRegistry.class)
    public InternalArtifactBindingPolicyRegistry internalArtifactBindingPolicyRegistry(
            List<InternalArtifactBindingPolicy> policies
    ) {
        return new InternalArtifactBindingPolicyRegistry(policies);
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock fileClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnBean({
            FileRepository.class,
            PlatformTransactionManager.class
    })
    @ConditionalOnMissingBean(InternalProcessingBindingService.class)
    public InternalProcessingBindingService internalProcessingBindingService(
            FileRepository repository,
            Clock clock,
            PlatformTransactionManager transactionManager,
            List<FileMutationGuard> mutationGuards
    ) {
        return new InternalProcessingBindingService(
                repository,
                MybatisPlusIdGenerator::nextId,
                clock,
                mutationGuards
        );
    }

    @Bean
    @ConditionalOnBean({
            FileRepository.class,
            ObjectStoragePort.class
    })
    @ConditionalOnMissingBean(FileApplicationService.class)
    public FileApplicationService fileApplicationService(
            FileRepository repository,
            ObjectStoragePort storage,
            FileCodeGenerator fileCodeGenerator,
            Clock clock,
            FileProperties properties,
            List<FileMutationGuard> mutationGuards
    ) {
        return new FileApplicationService(
                repository,
                storage,
                MybatisPlusIdGenerator::nextId,
                fileCodeGenerator,
                clock,
                properties,
                mutationGuards
        );
    }

    @Bean
    @ConditionalOnBean({
            FileRepository.class,
            ObjectStoragePort.class,
            PlatformTransactionManager.class
    })
    @ConditionalOnMissingBean(InternalArtifactApplicationService.class)
    public InternalArtifactApplicationService internalArtifactApplicationService(
            FileRepository repository,
            ObjectStoragePort storage,
            FileCodeGenerator fileCodeGenerator,
            Clock clock,
            FileProperties properties,
            InternalArtifactBindingPolicyRegistry artifactPolicies,
            PlatformTransactionManager transactionManager,
            io.saasforge.security.AppContextResolver appContextResolver,
            List<FileMutationGuard> mutationGuards
    ) {
        return new InternalArtifactApplicationService(
                repository,
                storage,
                MybatisPlusIdGenerator::nextId,
                fileCodeGenerator,
                clock,
                properties,
                artifactPolicies,
                appContextResolver,
                mutationGuards
        );
    }

    @Bean
    @ConditionalOnBean({io.saasforge.file.port.FileObjectDeletionRepository.class, FileRepository.class, ObjectStoragePort.class, PlatformTransactionManager.class, io.saasforge.retention.port.RetentionPhysicalCleanupGuard.class})
    @ConditionalOnMissingBean(io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor.class)
    public io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor fileObjectDeletionRetentionContributor(
            io.saasforge.file.port.FileObjectDeletionRepository intents, FileRepository files,
            ObjectStoragePort storage, PlatformTransactionManager manager, io.saasforge.retention.port.RetentionPhysicalCleanupGuard physicalCleanup) {
        return new io.saasforge.file.adapter.retention.FileObjectDeletionRetentionContributor(intents, files, storage, manager, physicalCleanup);
    }

    @Bean
    @ConditionalOnBean({InternalFileUploadCleanupRepository.class, FileRepository.class, ObjectStoragePort.class, PlatformTransactionManager.class})
    @ConditionalOnMissingBean(InternalFileUploadRetentionContributor.class)
    public InternalFileUploadRetentionContributor internalFileUploadRetentionContributor(
            InternalFileUploadCleanupRepository cleanupRepository, FileRepository repository,
            List<FileMutationGuard> mutationGuards) {
        return new InternalFileUploadRetentionContributor(cleanupRepository, repository, mutationGuards);
    }

    @Bean
    @ConditionalOnBean({
            FileRepository.class,
            ObjectStoragePort.class,
            PlatformTransactionManager.class
    })
    @ConditionalOnMissingBean(TemporaryFileLifecycleApplicationService.class)
    public TemporaryFileLifecycleApplicationService temporaryFileLifecycleApplicationService(
            FileRepository repository,
            ObjectStoragePort storage,
            PlatformTransactionManager transactionManager,
            List<FileMutationGuard> mutationGuards
    ) {
        return new TemporaryFileLifecycleApplicationService(
                repository,
                storage,
                transactionManager,
                mutationGuards
        );
    }
}
