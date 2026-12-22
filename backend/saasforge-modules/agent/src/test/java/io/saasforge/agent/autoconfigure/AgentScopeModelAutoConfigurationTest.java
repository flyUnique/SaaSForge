package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelFactory;
import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.port.AiModelProfileRegistry;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

class AgentScopeModelAutoConfigurationTest {
    @Test
    void registersFactoryAndObservationFromExternalDependenciesWithoutSelfBeanConditions() {
        runner()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentScopeModelFactory.class)
                                        .hasSingleBean(AgentModelProfileCompatibilityPort.class)
                                        .hasSingleBean(AgentScopeModelObservation.Factory.class));
    }

    @Test
    void customCompatibilityPortKeepsTheDefaultModelFactoryWithoutDuplicatingThePort() {
        var compatibility = mock(AgentModelProfileCompatibilityPort.class);
        runner().withBean(AgentModelProfileCompatibilityPort.class, () -> compatibility)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentScopeModelFactory.class)
                            .hasSingleBean(AgentModelProfileCompatibilityPort.class);
                    assertThat(context.getBean(AgentModelProfileCompatibilityPort.class)).isSameAs(compatibility);
                });
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentScopeModelAutoConfiguration.class))
                .withBean(AiProperties.class, AiProperties::new)
                .withBean(AiModelProfileRegistry.class, () -> mock(AiModelProfileRegistry.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(
                        AgentSessionLeaseRepository.class,
                        () -> mock(AgentSessionLeaseRepository.class))
                .withBean(
                        AgentRuntimeGovernancePort.class,
                        () -> mock(AgentRuntimeGovernancePort.class))
                .withBean(
                        AiInvocationLifecycleService.class,
                        () -> mock(AiInvocationLifecycleService.class))
                .withBean(AgentRunStepRepository.class, () -> mock(AgentRunStepRepository.class))
                .withBean(
                        "agentTransactionOperations",
                        TransactionOperations.class,
                        TransactionOperations::withoutTransaction)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 101L)
                .withBean(
                        io.saasforge.agent.application.runtime.AgentMonotonicTimeSource.class,
                        io.saasforge.agent.application.runtime.AgentMonotonicTimeSource::system)
                .withBean(
                        io.saasforge.agent.port.AgentMetrics.class,
                        io.saasforge.agent.port.AgentMetrics::noop)
                .withBean(Clock.class, Clock::systemUTC);
    }
}
