package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.mcp.AgentMcpConnectionService;
import io.saasforge.agent.application.runtime.McpCapabilityExecutor;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentMcpAutoConfigurationTest {

    @Test
    void registersMcpConnectionServiceWhenFeatureAndDependenciesAreComplete() {
        mcpContext(true, true, true, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentMcpConnectionService.class)
                        .hasSingleBean(io.saasforge.agent.application.mcp.AgentMcpDiscoveryService.class)
                        .hasSingleBean(io.saasforge.agent.application.mcp.AgentMcpToolPublicationService.class)
                        .hasSingleBean(io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator.class)
                        .hasSingleBean(McpCapabilityExecutor.class)
                        .hasSingleBean(CapabilityExecutor.class));
    }

    @Test
    void registersMcpConnectionServiceWithoutRemoteModelConfiguration() {
        mcpContext(false, true, true, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentMcpConnectionService.class));
    }

    @Test
    void backsOffWhenPersistenceDependencyMissing() {
        mcpContext(true, false, true, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentMcpConnectionService.class));

        mcpContext(true, true, false, true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentMcpConnectionService.class));
    }

    @Test
    void backsOffMcpExecutorWhenClientIsMissing() {
        mcpContext(true, true, true, false)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentMcpConnectionService.class)
                        .doesNotHaveBean(McpCapabilityExecutor.class));
    }

    private static ApplicationContextRunner mcpContext(
            boolean enabled,
            boolean includeRepository,
            boolean includeTransactionOperations,
            boolean includeClient
    ) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentFoundationAutoConfiguration.class,
                        AgentMcpAutoConfiguration.class))

                .withBean(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class, () -> org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L);
        if (includeRepository) {
            runner = runner.withBean(AgentMcpConnectionRepository.class, () -> mock(AgentMcpConnectionRepository.class))
                    .withBean(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class,
                            () -> mock(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class));
        }
        if (includeTransactionOperations) {
            runner = runner.withBean("agentTransactionOperations", TransactionOperations.class, () -> mock(TransactionOperations.class));
        }
        if (includeClient) {
            runner = runner.withBean(AgentMcpClient.class, () -> mock(AgentMcpClient.class));
        }
        return runner;
    }
}
