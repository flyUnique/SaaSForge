package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.agentscope.AgentScopeSessionAssembler;
import io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentNativeOutputMapper;
import io.saasforge.agent.adapter.persistence.mybatis.runtime.AgentRunResultMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentExecutionPort;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentAsyncJobStatusPort;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.function.Supplier;

class AgentScopeAutoConfigurationTest {
    @Test
    void registersExactlyOneExecutionPortAndAllHostDependenciesEvenWhenAiIsDisabled() {
        runner()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentExecutionPort.class)
                                        .hasSingleBean(AgentScopeSessionAssembler.class)
                                        .hasSingleBean(AgentRunHostService.class)
                                        .hasSingleBean(AgentRunResultRepository.class));
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScopeAutoConfiguration.class))
                .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                .withBean(AgentRunEventRepository.class, () -> mock(AgentRunEventRepository.class))
                .withBean(AgentRunStepRepository.class, () -> mock(AgentRunStepRepository.class))
                .withBean(AgentToolCallRepository.class, () -> mock(AgentToolCallRepository.class))
                .withBean(AgentMessageRepository.class, () -> mock(AgentMessageRepository.class))
                .withBean(AgentThreadRepository.class, () -> mock(AgentThreadRepository.class))
                .withBean(
                        AgentCurrentSecurityContextResolver.class,
                        () -> mock(AgentCurrentSecurityContextResolver.class))
                .withBean(AgentAsyncJobStatusPort.class, () -> mock(AgentAsyncJobStatusPort.class))
                .withBean(
                        AgentSessionLeaseRepository.class,
                        () -> mock(AgentSessionLeaseRepository.class))
                .withBean(
                        AgentSessionSourcePolicy.class, () -> mock(AgentSessionSourcePolicy.class))
                .withBean(
                        AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(
                        AgentSkillReleaseRepository.class,
                        () -> mock(AgentSkillReleaseRepository.class))
                .withBean(AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class))
                .withBean(AgentApprovalRepository.class, () -> mock(AgentApprovalRepository.class))
                .withBean(AgentBudgetRepository.class, () -> mock(AgentBudgetRepository.class))
                .withBean(AgentRunResultMapper.class, () -> mock(AgentRunResultMapper.class))
                .withBean(AgentNativeOutputMapper.class, () -> mock(AgentNativeOutputMapper.class))
                .withBean(AgentScopeStateMapper.class, () -> mock(AgentScopeStateMapper.class))
                .withBean(
                        AgentScopeWorkspaceMapper.class,
                        () -> mock(AgentScopeWorkspaceMapper.class))
                .withBean(
                        AgentScopeToolkitFactory.class, () -> mock(AgentScopeToolkitFactory.class))
                .withBean(
                        EffectiveAgentPolicyResolver.class,
                        () -> mock(EffectiveAgentPolicyResolver.class))

                .withBean(
                        io.saasforge.agent.port.AgentMetrics.class,
                        io.saasforge.agent.port.AgentMetrics::noop)
                .withBean(AgentProperties.class, AgentProperties::new)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean(Clock.class, Clock::systemUTC);
    }
}
