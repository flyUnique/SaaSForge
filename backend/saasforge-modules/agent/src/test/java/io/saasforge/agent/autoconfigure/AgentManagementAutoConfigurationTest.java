package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.studio.AgentDraftService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiModelProfileRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

class AgentManagementAutoConfigurationTest {

    @Test
    void registersManagementServicesWhenFeatureAndDependenciesAreComplete() {
        managementContext()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentDefinitionService.class)
                        .hasSingleBean(AgentDraftService.class)
                        .hasSingleBean(AgentCapabilityCatalogQueryService.class)
                        .hasSingleBean(AgentModelProfileCatalogQueryService.class));
    }

    @Test
    void defaultAgentRegistersManagementQueryServices() {
        managementContext(true, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentDefinitionService.class)
                        .hasSingleBean(AgentCapabilityCatalogQueryService.class)
                        .hasSingleBean(AgentModelProfileCatalogQueryService.class)
                        .hasSingleBean(AgentDraftService.class)
                        .hasSingleBean(io.saasforge.agent.application.studio.AgentDraftMaterializationService.class)
                        .hasSingleBean(io.saasforge.agent.application.studio.AgentStudioPublishService.class)
                        .hasSingleBean(io.saasforge.agent.application.studio.AgentDefinitionCopyService.class));
    }

    @Test
    void registersManagementQueryServicesWithoutAiRuntimeBeans() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentManagementAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioPublicationAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration.class))

                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentAliasRepository.class, () -> mock(AgentAliasRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(PlatformHardPolicy.class, AgentManagementAutoConfigurationTest::policy)
                .withBean(AiModelProfileRegistry.class, StaticProfileRegistry::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(CapabilityExecutor.class, () -> mock(CapabilityExecutor.class))

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentDefinitionService.class)
                        .hasSingleBean(AgentCapabilityCatalogQueryService.class)
                        .hasSingleBean(AgentModelProfileCatalogQueryService.class)
                        .doesNotHaveBean(AgentReleaseValidator.class)
                        .doesNotHaveBean(AiInvocationRetentionPolicy.class)
                        .doesNotHaveBean(AgentModelProfileCompatibilityPort.class));
    }

    @Test
    void missingCapabilityExecutorStillRegistersManagementServicesWithEmptyExecutorList() {
        managementContext(true, false)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentDefinitionService.class)
                        .hasSingleBean(AgentCapabilityCatalogQueryService.class)
                        .hasSingleBean(AgentModelProfileCatalogQueryService.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        managementContext(true, true)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentDefinitionService.class).hasSingleBean(AgentDraftService.class));
    }

    private static ApplicationContextRunner managementContext() {
        return managementContext(true, true);
    }

    private static ApplicationContextRunner managementContext(
            boolean includeModelCapabilityResolver,
            boolean includeCapabilityExecutor) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentManagementAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioPublicationAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration.class))

                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AgentDraftRepository.class, () -> mock(AgentDraftRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentAliasRepository.class, () -> mock(AgentAliasRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(PlatformHardPolicy.class, AgentManagementAutoConfigurationTest::policy)
                .withBean(AiInvocationRetentionPolicy.class, () -> new AiInvocationRetentionPolicy(Duration.ofHours(1)))
                .withBean(AiModelProfileRegistry.class, () -> new StaticProfileRegistry())
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class));
        if (includeModelCapabilityResolver) {
            runner = runner.withBean(AgentModelProfileCompatibilityPort.class, () -> resolver());
        }
        if (includeCapabilityExecutor) {
            runner = runner.withBean(CapabilityExecutor.class, () -> mock(CapabilityExecutor.class));
        }

        return runner;
    }

    private static PlatformHardPolicy policy() {
        return new PlatformHardPolicy(
                true,
                8,
                16,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }

    private static AgentModelProfileCompatibilityPort resolver() {
        return (context,code,required) -> { };
    }

    private static final class StaticProfileRegistry implements AiModelProfileRegistry {

        @Override
        public AiModelProfile resolve(Long appId, String code) {
            return new AiModelProfile(code, "test-provider", "hidden-model", 128_000, 16_000);
        }

        @Override
        public List<AiModelProfile> listAvailable(Long appId) {
            return List.of(new AiModelProfile("planner-safe", "test-provider", "hidden-model", 128_000, 16_000));
        }
    }
}
