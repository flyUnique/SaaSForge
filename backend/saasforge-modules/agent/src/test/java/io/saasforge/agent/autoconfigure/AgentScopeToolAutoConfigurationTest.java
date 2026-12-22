package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.agentscope.tool.AgentScopeToolkitFactory;
import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.application.runtime.AgentRuntimeBudgetGuard;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityGateway;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.function.Supplier;

class AgentScopeToolAutoConfigurationTest {
    @Test
    void assemblesNativeToolsWithoutDependingOnItsOwnBeanConditions() {
        runner()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentNativeToolService.class)
                                        .hasSingleBean(AgentScopeToolkitFactory.class));
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScopeToolAutoConfiguration.class))
                .withBean(
                        AgentSessionLeaseRepository.class,
                        () -> mock(AgentSessionLeaseRepository.class))
                .withBean(
                        AgentCurrentSecurityContextResolver.class,
                        () -> mock(AgentCurrentSecurityContextResolver.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(
                        AgentCapabilityRepository.class,
                        () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentToolCallRepository.class, () -> mock(AgentToolCallRepository.class))
                .withBean(AgentRunStepRepository.class, () -> mock(AgentRunStepRepository.class))
                .withBean(AgentApprovalRepository.class, () -> mock(AgentApprovalRepository.class))
                .withBean(
                        AgentPayloadCodec.class,
                        () -> mock(AgentPayloadCodec.class))
                .withBean(CapabilityGateway.class, () -> mock(CapabilityGateway.class))
                .withBean(
                        EffectiveAgentPolicyResolver.class,
                        () -> mock(EffectiveAgentPolicyResolver.class))
                .withBean(AgentRuntimeBudgetGuard.class, () -> mock(AgentRuntimeBudgetGuard.class))
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 101L)
                .withBean(Clock.class, Clock::systemUTC);
    }
}
