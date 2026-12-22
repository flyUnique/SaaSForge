package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentSkillAutoConfigurationTest {

    @Test
    void registersSkillServiceWhenFeatureAndDependenciesAreComplete() {
        skillContext(true, true, true)
                .withBean(CapabilityExecutor.class, () -> mock(CapabilityExecutor.class))
                .withBean(io.saasforge.security.AuthorizationPort.class,
                        () -> mock(io.saasforge.security.AuthorizationPort.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentSkillService.class));
    }

    @Test
    void registersSkillServiceWithoutRemoteModelConfiguration() {
        skillContext(false, true, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentSkillService.class));
    }

    @Test
    void backsOffWhenPersistenceDependencyMissing() {
        skillContext(true, false, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentSkillService.class));

        skillContext(true, true, false)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentSkillService.class));
    }

    private static ApplicationContextRunner skillContext(
            boolean enabled,
            boolean includeRepositories,
            boolean includeTransactionOperations
    ) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentSkillAutoConfiguration.class))

                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(io.saasforge.agent.application.security.AgentManagementAccess.class,
                        () -> mock(io.saasforge.agent.application.security.AgentManagementAccess.class))
                .withBean(AgentSkillLifecycleRepository.class, () -> mock(AgentSkillLifecycleRepository.class))
                .withBean(AgentSkillImpactService.class, () -> mock(AgentSkillImpactService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L);
        if (includeRepositories) {
            runner = runner.withBean(
                    AgentSkillDefinitionRepository.class,
                    () -> mock(AgentSkillDefinitionRepository.class)
            );
            runner = runner.withBean(
                    AgentSkillReleaseRepository.class,
                    () -> mock(AgentSkillReleaseRepository.class)
            );
            runner = runner.withBean(
                    AgentCapabilityRepository.class,
                    () -> mock(AgentCapabilityRepository.class)
            );
        }
        if (includeTransactionOperations) {
            runner = runner.withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class));
        }
        return runner;
    }
}
