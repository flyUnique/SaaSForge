package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.adapter.event.MetadataReleaseReadyEventListener;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {MetadataReleaseCoreConfiguration.class, MetadataReleaseBindingConfiguration.class,
        MetadataReleaseFileConfiguration.class, MetadataReleasePersistenceAutoConfiguration.class,
        IamPersistenceAutoConfiguration.class, AppContextResolverConfiguration.class, EventRuntimeAutoConfiguration.class,
        MetadataReleaseRequesterConfiguration.class})
@ConditionalOnBean({ReleaseInstallationRepository.class, EnvironmentBindingRepository.class, PortableArtifactJson.class,
        MetadataContributor.class, io.saasforge.metadatarelease.port.InstallationMaterialRepository.class,
        io.saasforge.metadatarelease.port.PreparationExecutionPort.class, io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, io.saasforge.metadatarelease.core.InstallationOwnerResolver.class,
        io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class, io.saasforge.metadatarelease.core.ReleaseAttachmentService.class,
        io.saasforge.metadatarelease.core.ReleaseBundleService.class, EventPublisher.class, PlatformTransactionManager.class, Clock.class})
public class MetadataReleaseRuntimeConfiguration {

    @Bean
    @ConditionalOnMissingBean(ReleasePreflightService.class)
    ReleasePreflightService releasePreflightService(
            List<MetadataContributor> contributors, ReleaseInstallationRepository installations,
            EnvironmentBindingRepository bindings, PortableArtifactJson json, PlatformTransactionManager transactionManager,
            io.saasforge.metadatarelease.core.ReleaseBundleService bundleService,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        return new ReleasePreflightService(
                contributors, installations, bindings, json,
                new TransactionTemplate(transactionManager),bundleService,authorization);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.metadatarelease.core.InstallationPreparationCoordinator.class)
    io.saasforge.metadatarelease.core.InstallationPreparationCoordinator installationPreparationCoordinator(
            List<MetadataContributor> contributors, ReleaseInstallationRepository installations,
            EnvironmentBindingRepository bindings, io.saasforge.metadatarelease.port.InstallationMaterialRepository materials,
            io.saasforge.metadatarelease.core.InstallationOwnerResolver owners,
            io.saasforge.metadatarelease.core.EnvironmentBindingRegistry registry,
            io.saasforge.metadatarelease.core.ReleaseAttachmentService attachments,
            io.saasforge.metadatarelease.core.ReleaseBundleService bundleService,
            io.saasforge.metadatarelease.port.PreparationExecutionPort executionPort,
            Clock clock, PlatformTransactionManager transactionManager) {
        return new io.saasforge.metadatarelease.core.InstallationPreparationCoordinator(contributors,installations,bindings,
                materials,owners,registry,attachments,bundleService,executionPort,clock,
                io.saasforge.common.id.MybatisPlusIdGenerator::nextId,new TransactionTemplate(transactionManager));
    }

    @Bean
    @ConditionalOnMissingBean(ReleaseInstallationService.class)
    ReleaseInstallationService releaseInstallationService(
            List<MetadataContributor> contributors,
            ReleaseInstallationRepository installations,
            EnvironmentBindingRepository bindings,
            PortableArtifactJson json,
            PlatformTransactionManager transactionManager,
            EventPublisher events,
            io.saasforge.metadatarelease.core.ReleaseBundleService bundleService,
            io.saasforge.metadatarelease.core.InstallationPreparationCoordinator preparation,
            io.saasforge.metadatarelease.port.InstallationMaterialRepository materials,
            io.saasforge.metadatarelease.port.PreparationExecutionPort executionPort, Clock clock,
            io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort authorization
    ) {
        return new ReleaseInstallationService(
                contributors, installations, bindings, json,
                new TransactionTemplate(transactionManager), events,bundleService,preparation,materials,executionPort,clock,authorization);
    }

    @Bean
    @ConditionalOnMissingBean(name = "metadataReleaseReadyOutboxListener")
    DomainEventListener metadataReleaseReadyOutboxListener() {
        return new MetadataReleaseReadyEventListener();
    }

    @Bean
    @ConditionalOnBean({MetadataReleaseInstallJobHandler.InstallationAccessResolver.class, AsyncJobProgressService.class})
    @ConditionalOnMissingBean(MetadataReleaseInstallJobHandler.class)
    MetadataReleaseInstallJobHandler metadataReleaseInstallJobHandler(
            ReleaseInstallationService installations,
            MetadataReleaseInstallJobHandler.InstallationAccessResolver requester,
            Clock clock,
            AsyncJobProgressService progress
    ) {
        return new MetadataReleaseInstallJobHandler(
                installations,
                requester,
                clock, progress);
    }
}
