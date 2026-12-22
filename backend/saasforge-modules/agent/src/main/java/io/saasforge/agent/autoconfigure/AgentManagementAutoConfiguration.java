package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.studio.AgentDefinitionCopyService;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.application.studio.AgentDraftValidation;
import io.saasforge.agent.application.studio.AgentStudioPublishService;
import io.saasforge.agent.application.studio.AgentStudioRollbackService;
import io.saasforge.agent.application.studio.AgentStudioShellService;
import io.saasforge.agent.application.studio.AgentStudioVersionQueryService;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.ai.autoconfigure.AiPersistenceAutoConfiguration;
import io.saasforge.ai.autoconfigure.AiRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiModelProfileRegistry;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(
        after = {
            AgentFoundationAutoConfiguration.class,
            AgentPersistenceAutoConfiguration.class,
            AgentRuntimeAutoConfiguration.class,
            AiPersistenceAutoConfiguration.class,
            AiRuntimeAutoConfiguration.class,
            AgentScopeModelAutoConfiguration.class
        })
@ConditionalOnBean({io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class,
    AgentDefinitionRepository.class,
    AgentReleaseRepository.class,
    AgentAliasRepository.class,
    AgentCapabilityRepository.class,
    AgentSkillReleaseRepository.class,
    PlatformHardPolicy.class,
    TransactionOperations.class,
    Clock.class
})
public class AgentManagementAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AiInvocationRetentionPolicy.class)
    public AgentReleaseValidator agentReleaseValidator(
            PlatformHardPolicy platformHardPolicy,
            AiInvocationRetentionPolicy aiInvocationRetentionPolicy) {
        return new AgentReleaseValidator(platformHardPolicy, aiInvocationRetentionPolicy);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentDefinitionService agentDefinitionService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            AgentCapabilityRepository capabilities,
            AgentSkillReleaseRepository skillReleases,
            ObjectProvider<AgentReleaseValidator> releaseValidator,
            ObjectProvider<AgentModelProfileCompatibilityPort> modelProfileCapabilityResolver,
            ObjectProvider<CapabilityExecutor> executors,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock, io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections) {
        return new AgentDefinitionService(
                definitions,
                releases,
                aliases,
                capabilities,
                skillReleases,
                releaseValidator.getIfAvailable(),
                modelProfileCapabilityResolver.getIfAvailable(),
                executors.orderedStream().toList(),
                transactions,
                idSupplier,
                clock, selections);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AgentDraftRepository.class)
    public AgentDraftService agentDraftService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            AgentReleaseRepository releases) {
        return new AgentDraftService(
                definitions,
                drafts,
                transactions,
                idSupplier,
                clock,
                new AgentDraftValidation(),
                releases);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AgentDraftRepository.class)
    public AgentStudioShellService agentStudioShellService(
            AgentDefinitionRepository definitions,
            AgentDraftRepository drafts,
            AgentAliasRepository aliases) {
        return new AgentStudioShellService(definitions, drafts, aliases);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AgentDraftRepository.class)
    public AgentDefinitionCopyService agentDefinitionCopyService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentDefinitionService definitionService,
            AgentDraftService draftService,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions) {
        return new AgentDefinitionCopyService(
                definitions, releases, definitionService, draftService, transactions);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentStudioVersionQueryService agentStudioVersionQueryService(
            AgentDefinitionRepository definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases) {
        return new AgentStudioVersionQueryService(definitions, releases, aliases);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentStudioRollbackService agentStudioRollbackService(
            AgentDefinitionService definitions,
            AgentReleaseRepository releases,
            AgentAliasRepository aliases,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions) {
        return new AgentStudioRollbackService(
                definitions,
                releases,
                aliases,
                transactions);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentCapabilityCatalogQueryService agentCapabilityCatalogQueryService(
            AgentCapabilityRepository capabilities, ObjectProvider<CapabilityExecutor> executors) {
        return new AgentCapabilityCatalogQueryService(
                capabilities, executors.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(AiModelProfileRegistry.class)
    public AgentModelProfileCatalogQueryService agentModelProfileCatalogQueryService(
            AiModelProfileRegistry registry,
            ObjectProvider<AgentModelProfileCompatibilityPort> compatibility) {
        return new AgentModelProfileCatalogQueryService(registry, compatibility::getIfAvailable);
    }
}
