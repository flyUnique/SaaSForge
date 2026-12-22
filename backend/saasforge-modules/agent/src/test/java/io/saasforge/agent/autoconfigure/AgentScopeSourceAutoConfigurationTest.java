package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.persistence.mybatis.session.AgentSessionSourceMapper;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentOutputEventProjection;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

class AgentScopeSourceAutoConfigurationTest {
    @Test
    void assemblesPolicyAndProjectionWithoutSelfBeanConditions() {
        runner()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentSessionSourcePolicy.class)
                                        .hasSingleBean(AgentOutputEventProjection.class)
                                        .hasSingleBean(io.saasforge.agent.application.mcp.AgentMcpSkillContextService.class)
                                        .hasSingleBean(
                                                io.saasforge.agent.application.runtime
                                                        .AgentMessageSourceValidator.class));
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScopeSourceAutoConfiguration.class))
                .withBean(
                        AgentSessionSourceMapper.class, () -> mock(AgentSessionSourceMapper.class))
                .withBean(
                        AgentSessionLeaseRepository.class,
                        () -> mock(AgentSessionLeaseRepository.class))
                .withBean(AgentMessageRepository.class, () -> mock(AgentMessageRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(
                        AgentCapabilityRepository.class,
                        () -> mock(AgentCapabilityRepository.class))
                .withBean(
                        AgentSkillReleaseRepository.class,
                        () -> mock(AgentSkillReleaseRepository.class))
                .withBean(
                        AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(
                        "agentTransactionOperations",
                        TransactionOperations.class,
                        () -> mock(TransactionOperations.class))
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean(Clock.class, Clock::systemUTC);
    }
}
