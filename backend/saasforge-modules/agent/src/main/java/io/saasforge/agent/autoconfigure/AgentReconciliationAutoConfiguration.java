package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.approval.AgentApprovalExpiryReconciler;
import io.saasforge.agent.application.approval.AgentApprovalExpiryService;
import io.saasforge.agent.application.definition.AgentStagedReleaseCleanupReconciler;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciler;
import io.saasforge.agent.application.runtime.AgentRunDeliveryReconciliationService;
import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRunResumeCoordinator;
import io.saasforge.agent.application.runtime.AgentRunWakeupReconciler;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.metadata.AgentDraftRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobScheduler;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;

@AutoConfiguration(
        after = {AsyncTaskRuntimeAutoConfiguration.class, AgentRunControlAutoConfiguration.class})
@ConditionalOnBean(
        value = {
            AsyncJobScheduler.class,
            AsyncJobControlService.class,
            AgentRunRepository.class,
            AgentToolCallRepository.class,
            AgentApprovalRepository.class,
            AgentRunHostService.class,
            AgentRunResumeCoordinator.class,
            AgentRunDeliveryReconciliationService.class,
            Clock.class
        },
        name = "agentTransactionOperations")
public class AgentReconciliationAutoConfiguration {

    static final int APPROVAL_EXPIRY_ORDER = 100;
    static final int WAKEUP_ORDER = 200;
    static final int DELIVERY_ORDER = 300;
    static final int STAGED_RELEASE_CLEANUP_ORDER = 400;

    @Bean
    @ConditionalOnMissingBean
    public AgentApprovalExpiryService agentApprovalExpiryService(
            AgentApprovalRepository approvals,
            AgentRunRepository runs,
            AgentToolCallRepository toolCalls,
            AgentRunHostService coordinator,
            AsyncJobControlService jobControl,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            Clock clock,
            io.saasforge.agent.port.session.AgentSessionLeaseRepository leases,
            io.saasforge.agent.application.runtime.AgentAfterCommitActions afterCommit) {
        return new AgentApprovalExpiryService(
                approvals,
                runs,
                toolCalls,
                coordinator,
                jobControl,
                transactions,
                clock,
                leases,
                afterCommit);
    }

    @Bean
    @Order(APPROVAL_EXPIRY_ORDER)
    @ConditionalOnMissingBean
    public AgentApprovalExpiryReconciler agentApprovalExpiryReconciler(
            AgentApprovalRepository approvals,
            AgentApprovalExpiryService expiryService,
            Clock clock) {
        return new AgentApprovalExpiryReconciler(approvals, expiryService, clock);
    }

    @Bean
    @Order(WAKEUP_ORDER)
    @ConditionalOnMissingBean
    public AgentRunWakeupReconciler agentRunWakeupReconciler(
            AgentRunRepository runs, AgentRunResumeCoordinator resumeCoordinator) {
        return new AgentRunWakeupReconciler(runs, resumeCoordinator);
    }

    @Bean
    @Order(DELIVERY_ORDER)
    @ConditionalOnMissingBean
    public AgentRunDeliveryReconciler agentRunDeliveryReconciler(
            AgentRunRepository runs, AgentRunDeliveryReconciliationService deliveryService) {
        return new AgentRunDeliveryReconciler(runs, deliveryService);
    }

    @Bean
    @Order(STAGED_RELEASE_CLEANUP_ORDER)
    @ConditionalOnMissingBean
    @ConditionalOnBean({AgentReleaseRepository.class, AgentDraftRepository.class})
    public AgentStagedReleaseCleanupReconciler agentStagedReleaseCleanupReconciler(
            AgentReleaseRepository releases,
            AgentDraftRepository drafts,
            AgentRunRepository runs,
            @Qualifier("agentTransactionOperations") TransactionOperations transactions,
            Clock clock,
            @Value("${saasforge.agent.studio.staged-release-retention:PT24H}") String retention) {
        return new AgentStagedReleaseCleanupReconciler(
                releases, drafts, runs, transactions, clock, Duration.parse(retention));
    }
}
