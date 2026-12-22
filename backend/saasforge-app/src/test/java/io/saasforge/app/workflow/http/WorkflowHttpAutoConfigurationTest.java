package io.saasforge.app.workflow.http;

import io.saasforge.app.credential.http.HttpExecutionOwnerPolicy;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import io.saasforge.workflow.port.graph.WorkflowOwnedSignalWait;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowHttpAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowHttpAutoConfiguration.class));

    @Test
    void fullRuntimeRegistersOneOwnerResolverWorkerAndRecoveryContributor() {
        runner.withBean(WorkflowSignalService.class, () -> mock(WorkflowSignalService.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(HttpInvocationService.class, () -> mock(HttpInvocationService.class))
                .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(WorkflowInstanceRepository.class, () -> mock(WorkflowInstanceRepository.class))
                .withBean(WorkflowGraphRunRepository.class, () -> mock(WorkflowGraphRunRepository.class))
                .withBean(WorkflowPublishedReleaseLoader.class, () -> mock(WorkflowPublishedReleaseLoader.class))
                .withBean(WorkflowRunExecutionAuthorityRepository.class, () -> mock(WorkflowRunExecutionAuthorityRepository.class))
                .withBean(HttpEndpointProfileRepository.class, () -> mock(HttpEndpointProfileRepository.class))
                .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(WorkflowRuntimeTransactions.class, WorkflowRuntimeTransactions::direct)
                .withBean(WorkflowGraphExecutionScheduler.class, () -> mock(WorkflowGraphExecutionScheduler.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowNodeExecutorResolver.class).hasSingleBean(WorkflowOwnedSignalWait.class)
                            .hasSingleBean(AsyncJobHandler.class).hasSingleBean(HttpExecutionOwnerPolicy.class)
                            .hasSingleBean(AsyncJobHook.class).hasSingleBean(AsyncJobReconciliationContributor.class);
                    assertThat(context.getBean(AsyncJobHandler.class).jobType()).isEqualTo("workflow-http");
                    assertThat(context.getBean(HttpExecutionOwnerPolicy.class).jobType()).isEqualTo("workflow-http");
                });
    }

    @Test
    void anIncompleteRuntimeOffersNoHttpExecution() {
        runner.withBean(WorkflowSignalService.class, () -> mock(WorkflowSignalService.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> assertThat(context).doesNotHaveBean(WorkflowNodeExecutorResolver.class)
                        .doesNotHaveBean(WorkflowOwnedSignalWait.class).doesNotHaveBean(AsyncJobHandler.class));
    }
}
