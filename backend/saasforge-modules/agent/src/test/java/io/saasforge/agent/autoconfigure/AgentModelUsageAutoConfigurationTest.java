package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.persistence.runtime.AgentModelUsageReconciliation;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

class AgentModelUsageAutoConfigurationTest {
    @Test
    void recoveryRegistersByDefaultWithoutImAndRequiresGovernance() {
        var runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(AgentModelUsageAutoConfiguration.class))
                        .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                        .withBean(ObjectMapper.class, ObjectMapper::new)
                        .withBean(
                                AgentRuntimeGovernancePort.class,
                                () -> mock(AgentRuntimeGovernancePort.class));
        runner
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentModelUsageReconciliation.class));
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentModelUsageAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(AgentModelUsageReconciliation.class));
    }
}
