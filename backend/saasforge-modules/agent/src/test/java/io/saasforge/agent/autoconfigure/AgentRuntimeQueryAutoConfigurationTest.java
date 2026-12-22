package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.agent.application.event.AgentRunEventQueryService;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.metadata.AgentAliasRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;

class AgentRuntimeQueryAutoConfigurationTest {

    @Test
    void registersThreadAndRuntimeQueryServicesWhenFeatureAndDependenciesAreComplete() {
        runtimeQueryContext(true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentThreadService.class)
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .hasSingleBean(AgentRunEventQueryService.class));
    }

    @Test
    void defaultAgentRegistersRuntimeQueryServices() {
        runtimeQueryContext(true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentThreadService.class)
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .hasSingleBean(AgentRunEventQueryService.class));
    }

    @Test
    void missingSensitiveProtectorBacksOffThreadServiceOnly() {
        runtimeQueryContext(false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentThreadService.class)
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .hasSingleBean(AgentRunEventQueryService.class));
    }

    @Test
    void eventQueryBacksOffWhenAnyEventPolicyDependencyIsMissing() {
        runtimeQueryContext(true, false, true, true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .doesNotHaveBean(AgentRunEventQueryService.class));

        runtimeQueryContext(true, true, false, true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .doesNotHaveBean(AgentRunEventQueryService.class));

        runtimeQueryContext(true, true, true, false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .doesNotHaveBean(AgentRunEventQueryService.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        runtimeQueryContext(true, true, true, true)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentThreadService.class)
                                        .hasSingleBean(AgentRuntimeQueryService.class)
                                        .hasSingleBean(AgentRunEventQueryService.class));
    }

    private static ApplicationContextRunner runtimeQueryContext(
            boolean includePayloadCodec) {
        return runtimeQueryContext(includePayloadCodec, true, true, true);
    }

    private static ApplicationContextRunner runtimeQueryContext(
            boolean includePayloadCodec,
            boolean includeEventRepository,
            boolean includePolicyRepository,
            boolean includePlatformHardPolicy) {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(AgentRuntimeQueryAutoConfiguration.class))

                        .withBean(AgentSessionLeaseRepository.class, () -> mock(AgentSessionLeaseRepository.class))
                        .withBean(
                                AgentAliasRepository.class, () -> mock(AgentAliasRepository.class))
                        .withBean(
                                AgentReleaseRepository.class,
                                () -> mock(AgentReleaseRepository.class))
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
                                AgentRunResultRepository.class,
                                () -> mock(AgentRunResultRepository.class))
                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                "agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                        .withBean(
                                "agentTransactionOperations",
                                TransactionOperations.class,
                                () -> mock(TransactionOperations.class));
        if (includePayloadCodec) {
            runner =
                    runner.withBean(
                            AgentPayloadCodec.class,
                            () -> mock(AgentPayloadCodec.class));
        }
        if (includeEventRepository) {
            runner =
                    runner.withBean(
                            AgentRunEventRepository.class,
                            () -> mock(AgentRunEventRepository.class));
        }
        if (includePolicyRepository) {
            runner =
                    runner.withBean(
                            AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class));
        }
        if (includePlatformHardPolicy) {
            runner =
                    runner.withBean(
                            PlatformHardPolicy.class,
                            AgentRuntimeQueryAutoConfigurationTest::policy);
        }

        return runner;
    }

    private static PlatformHardPolicy policy() {
        return new PlatformHardPolicy(
                true,
                8,
                16,
                3,
                600_000L,
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE);
    }
}
