package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        AgentRuntimeQueryAutoConfiguration.class,
        AgentRunControlAutoConfiguration.class
}, afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
@ConditionalOnBean({
        AgentApprovalRepository.class,
        AgentBudgetRepository.class
})
public class AgentGovernanceQueryAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentRunRepository.class, AgentToolCallRepository.class, AgentThreadRepository.class, AgentCapabilityRepository.class,
            AgentPayloadCodec.class, Clock.class})
    public AgentApprovalPreviewService agentApprovalPreviewService(AgentApprovalRepository approvals,
            AgentRunRepository runs, AgentToolCallRepository tools, AgentThreadRepository threads, AgentCapabilityRepository capabilities,
            AgentPayloadCodec payloadCodec, Clock clock) {
        return new AgentApprovalPreviewService(approvals, runs, tools, threads, capabilities, payloadCodec, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentApprovalQueryService agentApprovalQueryService(AgentApprovalRepository approvals) {
        return new AgentApprovalQueryService(approvals);
    }

    @Bean
    @ConditionalOnMissingBean
    public AgentUsageQueryService agentUsageQueryService(AgentBudgetRepository budgets) {
        return new AgentUsageQueryService(budgets);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
            AgentPolicyRepository.class,
            AgentReleaseRepository.class,
            AgentCapabilityRepository.class,
            PlatformHardPolicy.class,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class
    })
    public AgentPolicyManagementService agentPolicyManagementService(
            AgentPolicyRepository policies,
            AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities,
            PlatformHardPolicy platformHardPolicy,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectProvider<AgentMetrics> metrics,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authority
    ) {
        return new AgentPolicyManagementService(
                policies,
                releases,
                capabilities,
                platformHardPolicy,
                transactions,
                idSupplier,
                clock,
                metrics.getIfAvailable(AgentMetrics::noop),
                authority
        );
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({
            AgentRunRepository.class,
            AgentThreadRepository.class,
            AgentRunWakeupService.class
    })
    public AgentApprovalService agentApprovalService(
            AgentApprovalRepository approvals,
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunWakeupService wakeups,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            @Qualifier("agentIdSupplier") Supplier<Long> idSupplier,
            Clock clock,
            ObjectProvider<AgentMetrics> metrics
    ) {
        return new AgentApprovalService(
                approvals,
                runs,
                threads,
                wakeups,
                transactions,
                idSupplier,
                clock,
                metrics.getIfAvailable(AgentMetrics::noop)
        );
    }
}
