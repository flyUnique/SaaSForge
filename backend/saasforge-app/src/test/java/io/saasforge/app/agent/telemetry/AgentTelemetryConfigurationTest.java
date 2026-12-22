package io.saasforge.app.agent.telemetry;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.autoconfigure.AgentFoundationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentManagementAutoConfiguration;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentTelemetryConfigurationTest {

    @Test
    void managementAndTracingAssembleWithoutCentralAuditDependencies() {
        managementContext().run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(AgentDefinitionService.class).hasSingleBean(AgentTracePort.class));
    }

    private ApplicationContextRunner managementContext() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentTelemetryConfiguration.class,
                        AgentFoundationAutoConfiguration.class, AgentManagementAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioPublicationAutoConfiguration.class, io.saasforge.agent.autoconfigure.AgentStudioMaterializationAutoConfiguration.class))

                .withBean(AgentDefinitionRepository.class, () -> mock(AgentDefinitionRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentAliasRepository.class, () -> mock(AgentAliasRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentSkillReleaseRepository.class, () -> mock(AgentSkillReleaseRepository.class))
                .withBean(AgentPublicationSelectionPort.class, () -> mock(AgentPublicationSelectionPort.class))
                .withBean("agentTransactionOperations", TransactionOperations.class,
                        () -> mock(TransactionOperations.class));
    }
}
