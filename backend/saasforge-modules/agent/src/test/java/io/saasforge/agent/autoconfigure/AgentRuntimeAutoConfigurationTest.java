package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.application.runtime.AgentFinalResponseValidator;
import io.saasforge.agent.application.runtime.AgentMonotonicTimeSource;
import io.saasforge.agent.application.runtime.LocalTrustedCapabilityExecutor;
import io.saasforge.agent.config.AgentProperties;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityGateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

class AgentRuntimeAutoConfigurationTest {

    @Test
    void registersRuntimeCoreServicesOnlyWhenEnabledAndRepositoriesAreAvailable() {
        runtimeContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(
                                                io.saasforge.agent.application.runtime
                                                        .EffectiveAgentPolicyResolver.class)
                                        .hasSingleBean(
                                                io.saasforge.agent.application.runtime
                                                        .AgentRuntimeBudgetGuard.class)
                                        .hasSingleBean(AgentFinalResponseValidator.class)
                                        .hasSingleBean(AgentMonotonicTimeSource.class)
                                        .hasSingleBean(AgentRuntimeGovernancePort.class)
                                        .hasSingleBean(AgentFinalResponseValidator.class)
                                        .hasSingleBean(AgentRuntimeGovernancePort.class)
                                        .hasSingleBean(LocalTrustedCapabilityExecutor.class)
                                        .hasSingleBean(CapabilityGateway.class)
                                        .hasSingleBean(AgentMonotonicTimeSource.class));
    }

    @Test
    void backsOffWhenRuntimeRepositoriesAreMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentRuntimeAutoConfiguration.class))

                .withBean(AgentProperties.class, AgentProperties::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean(
                        "agentTransactionOperations",
                        TransactionOperations.class,
                        () -> mock(TransactionOperations.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentMonotonicTimeSource.class));
    }

    @Test
    void backsOffContextBuilderWhenSkillReleaseRepositoryIsMissing() {
        runtimeContext( false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentFinalResponseValidator.class)
                                        .doesNotHaveBean(AgentMonotonicTimeSource.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        runtimeContext()
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(
                                                io.saasforge.agent.application.runtime
                                                        .EffectiveAgentPolicyResolver.class)
                                        .hasSingleBean(
                                                io.saasforge.agent.application.runtime
                                                        .AgentRuntimeBudgetGuard.class)
                                        .hasSingleBean(AgentFinalResponseValidator.class)
                                        .hasSingleBean(AgentMonotonicTimeSource.class)
                                        .hasSingleBean(AgentFinalResponseValidator.class)
                                        .hasSingleBean(AgentRuntimeGovernancePort.class)
                                        .hasSingleBean(AgentRuntimeGovernancePort.class)
                                        .hasSingleBean(CapabilityGateway.class));
    }

    private static ApplicationContextRunner runtimeContext() {
        return runtimeContext(true);
    }

    private static ApplicationContextRunner runtimeContext(boolean includeSkillReleaseRepository) {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(AgentRuntimeAutoConfiguration.class))

                        .withBean(AgentProperties.class, AgentProperties::new)
                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                "agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                        .withBean(
                                "agentTransactionOperations",
                                TransactionOperations.class,
                                () -> mock(TransactionOperations.class))
                        .withBean(
                                AgentThreadRepository.class,
                                () -> mock(AgentThreadRepository.class))
                        .withBean(
                                AgentMessageRepository.class,
                                () -> mock(AgentMessageRepository.class))
                        .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                        .withBean(
                                AgentRunStepRepository.class,
                                () -> mock(AgentRunStepRepository.class))
                        .withBean(
                                AgentToolCallRepository.class,
                                () -> mock(AgentToolCallRepository.class))
                        .withBean(
                                AgentRunEventRepository.class,
                                () -> mock(AgentRunEventRepository.class))
                        .withBean(
                                AgentReleaseRepository.class,
                                () -> mock(AgentReleaseRepository.class))
                        .withBean(
                                io.saasforge.agent.port.metadata.AgentPolicyRepository.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.port.metadata
                                                        .AgentPolicyRepository.class))
                        .withBean(
                                AgentCapabilityRepository.class,
                                () -> mock(AgentCapabilityRepository.class))
                        .withBean(
                                AgentApprovalRepository.class,
                                () -> mock(AgentApprovalRepository.class))
                        .withBean(
                                AgentBudgetRepository.class,
                                () -> mock(AgentBudgetRepository.class))
                        .withBean(
                                AgentPayloadCodec.class,
                                () -> mock(AgentPayloadCodec.class));
        if (includeSkillReleaseRepository) {
            runner =
                    runner.withBean(
                            AgentSkillReleaseRepository.class,
                            () -> mock(AgentSkillReleaseRepository.class));
        }

        return runner;
    }
}
