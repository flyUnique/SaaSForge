package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentGovernanceQueryAutoConfigurationTest {

    @Test
    void registersPreviewWithPayloadProtection() {
        governanceContext(true)
                .withBean(io.saasforge.agent.port.runtime.AgentToolCallRepository.class,
                        () -> mock(io.saasforge.agent.port.runtime.AgentToolCallRepository.class))
                .withBean(io.saasforge.agent.port.payload.AgentPayloadCodec.class,
                        () -> mock(io.saasforge.agent.port.payload.AgentPayloadCodec.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(io.saasforge.agent.application.approval.AgentApprovalPreviewService.class));
        governanceContext(true)
                .withBean(io.saasforge.agent.port.runtime.AgentToolCallRepository.class,
                        () -> mock(io.saasforge.agent.port.runtime.AgentToolCallRepository.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(io.saasforge.agent.application.approval.AgentApprovalPreviewService.class));
    }

    @Test
    void registersGovernanceApplicationServicesWhenFeatureAndDependenciesAreComplete() {
        governanceContext(true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentApprovalQueryService.class)
                        .hasSingleBean(AgentUsageQueryService.class)
                        .hasSingleBean(AgentPolicyManagementService.class)
                        .hasSingleBean(AgentApprovalService.class));
    }

    @Test
    void defaultAgentRegistersGovernanceQueryServices() {
        governanceContext(true)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentApprovalQueryService.class)
                        .hasSingleBean(AgentUsageQueryService.class)
                        .hasSingleBean(AgentPolicyManagementService.class)
                        .hasSingleBean(AgentApprovalService.class));
    }

    @Test
    void missingPolicyRepositoryBacksOffPolicyManagementOnly() {
        governanceContext(false)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentApprovalQueryService.class)
                        .hasSingleBean(AgentUsageQueryService.class)
                        .doesNotHaveBean(AgentPolicyManagementService.class)
                        .hasSingleBean(AgentApprovalService.class));
    }

    @Test
    void assemblesWithoutCentralAudit() {
        governanceContext(true)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentApprovalService.class).hasSingleBean(AgentPolicyManagementService.class));
    }

    @Test
    void missingFreshOwnershipAuthorizationBacksOffPolicyManagementOnly() {
        governanceContext(true, false).run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(AgentPolicyManagementService.class).hasSingleBean(AgentApprovalQueryService.class));
    }

    private static ApplicationContextRunner governanceContext(boolean includePolicyRepository) {
        return governanceContext(includePolicyRepository, true);
    }
    private static ApplicationContextRunner governanceContext(
            boolean includePolicyRepository, boolean includeOwnershipAuthorization
    ) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentGovernanceQueryAutoConfiguration.class))

                .withBean(AgentApprovalRepository.class, () -> mock(AgentApprovalRepository.class))
                .withBean(AgentBudgetRepository.class, () -> mock(AgentBudgetRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                .withBean(AgentThreadRepository.class, () -> mock(AgentThreadRepository.class))
                .withBean(AgentRunWakeupService.class, () -> mock(AgentRunWakeupService.class))
                .withBean(PlatformHardPolicy.class, AgentGovernanceQueryAutoConfigurationTest::platformHardPolicy)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AgentMetrics.class, AgentMetrics::noop)
                .withBean("agentIdSupplier", Supplier.class, () -> (Supplier<Long>) () -> 1L)
                .withBean("agentTransactionOperations", TransactionOperations.class,
                        AgentGovernanceQueryAutoConfigurationTest::transactions);
        if (includeOwnershipAuthorization) {
            runner = runner.withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class,
                    () -> mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        }
        if (includePolicyRepository) {
            runner = runner.withBean(AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class));
        }

        return runner;
    }

    private static TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private static PlatformHardPolicy platformHardPolicy() {
        return new PlatformHardPolicy(
                true,
                8,
                16,
                3,
                Duration.ofMinutes(10).toMillis(),
                128_000L,
                16_000L,
                1_048_576L,
                new AgentRetentionPolicy(Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30), Duration.ofDays(30)),
                new AgentTimingPolicy(Duration.ofMinutes(15)),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE
        );
    }
}
