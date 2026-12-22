package io.saasforge.agent.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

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
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;

class AgentReconciliationAutoConfigurationTest {

    @Test
    void registersOrderedContributorsForTheSharedAsyncJobScheduler() {
        reconciliationContext(true)
                .run(
                        context -> {
                            assertThat(context)
                                    .hasNotFailed()
                                    .hasSingleBean(AgentApprovalExpiryService.class)
                                    .hasSingleBean(AgentApprovalExpiryReconciler.class)
                                    .hasSingleBean(AgentRunWakeupReconciler.class)
                                    .hasSingleBean(AgentRunDeliveryReconciler.class)
                                    .hasSingleBean(AgentStagedReleaseCleanupReconciler.class);
                            assertThat(
                                            context.getBeanProvider(
                                                            AsyncJobReconciliationContributor.class)
                                                    .orderedStream()
                                                    .map(
                                                            contributor ->
                                                                    contributor
                                                                            .getClass()
                                                                            .getName()))
                                    .containsExactly(
                                            AgentApprovalExpiryReconciler.class.getName(),
                                            AgentRunWakeupReconciler.class.getName(),
                                            AgentRunDeliveryReconciler.class.getName(),
                                            AgentStagedReleaseCleanupReconciler.class.getName());
                        });
    }

    @Test
    void backsOffAllContributorsWithoutTheGenericAsyncJobScheduler() {
        reconciliationContext(false)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(AgentApprovalExpiryService.class)
                                        .doesNotHaveBean(AgentApprovalExpiryReconciler.class)
                                        .doesNotHaveBean(AgentRunWakeupReconciler.class)
                                        .doesNotHaveBean(AgentRunDeliveryReconciler.class)
                                        .doesNotHaveBean(
                                                AgentStagedReleaseCleanupReconciler.class));
    }

    private static ApplicationContextRunner reconciliationContext(boolean includeScheduler) {
        ApplicationContextRunner runner =
                new ApplicationContextRunner()
                        .withConfiguration(
                                AutoConfigurations.of(AgentReconciliationAutoConfiguration.class))

                        .withBean(Clock.class, Clock::systemUTC)
                        .withBean(
                                io.saasforge.agent.port.session.AgentSessionLeaseRepository.class,
                                () ->
                                        mock(
                                                io.saasforge.agent.port.session
                                                        .AgentSessionLeaseRepository.class))
                        .withBean(
                                io.saasforge.agent.application.runtime.AgentAfterCommitActions
                                        .class,
                                () ->
                                        new io.saasforge.agent.application.runtime
                                                .AgentAfterCommitActions(
                                                TransactionOperations.withoutTransaction()))
                        .withBean(
                                AgentApprovalRepository.class,
                                () -> mock(AgentApprovalRepository.class))
                        .withBean(AgentRunRepository.class, () -> mock(AgentRunRepository.class))
                        .withBean(
                                AgentReleaseRepository.class,
                                () -> mock(AgentReleaseRepository.class))
                        .withBean(
                                AgentDraftRepository.class, () -> mock(AgentDraftRepository.class))
                        .withBean(
                                AgentToolCallRepository.class,
                                () -> mock(AgentToolCallRepository.class))
                        .withBean(AgentRunHostService.class, () -> mock(AgentRunHostService.class))
                        .withBean(
                                AgentRunResumeCoordinator.class,
                                () -> mock(AgentRunResumeCoordinator.class))
                        .withBean(
                                AgentRunDeliveryReconciliationService.class,
                                () -> mock(AgentRunDeliveryReconciliationService.class))
                        .withBean(
                                AsyncJobControlService.class,
                                () -> mock(AsyncJobControlService.class))
                        .withBean(
                                "agentTransactionOperations",
                                TransactionOperations.class,
                                () -> mock(TransactionOperations.class));
        if (includeScheduler) {
            runner = runner.withBean(AsyncJobScheduler.class, () -> mock(AsyncJobScheduler.class));
        }
        return runner;
    }
}
