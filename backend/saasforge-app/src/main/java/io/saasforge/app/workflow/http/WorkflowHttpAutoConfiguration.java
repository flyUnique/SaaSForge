package io.saasforge.app.workflow.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.app.workflow.config.WorkflowGraphExecutionAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.httpclient.autoconfigure.HttpClientRuntimeAutoConfiguration;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoader;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

@AutoConfiguration(after = {WorkflowGraphExecutionAutoConfiguration.class, HttpClientRuntimeAutoConfiguration.class})
@ConditionalOnBean({WorkflowSignalService.class, AsyncJobService.class, HttpInvocationService.class})
public class WorkflowHttpAutoConfiguration {

    @Bean
    WorkflowHttpJobStore workflowHttpJobStore(JdbcClient jdbc) {
        return new WorkflowHttpJobStore(jdbc);
    }

    @Bean
    WorkflowHttpExecutionAuthority workflowHttpExecutionAuthority(WorkflowHttpJobStore bindings, AsyncJobRepository jobs,
            WorkflowInstanceRepository instances, WorkflowGraphRunRepository graph, WorkflowPublishedReleaseLoader releases,
            WorkflowRunExecutionAuthorityRepository authorities, HttpEndpointProfileRepository profiles,
            CurrentCredentialUser users, Clock clock) {
        return new WorkflowHttpExecutionAuthority(bindings, jobs, instances, graph, releases, authorities, profiles, users, clock);
    }

    @Bean
    WorkflowHttpNode workflowHttpNode(AsyncJobService jobs, WorkflowHttpJobStore bindings,
            WorkflowHttpExecutionAuthority authority) {
        return new WorkflowHttpNode(jobs, bindings, authority);
    }

    @Bean
    WorkflowHttpProfileAccess workflowHttpProfileAccess(CurrentCredentialUser users, WorkflowHttpExecutionAuthority authority) {
        return new WorkflowHttpProfileAccess(users, authority);
    }

    @Bean
    WorkflowHttpJobHandler workflowHttpJobHandler(WorkflowHttpExecutionAuthority authority, WorkflowHttpJobStore bindings,
            WorkflowRuntimeTransactions transactions, HttpInvocationService invocations, Clock clock) {
        return new WorkflowHttpJobHandler(authority, bindings, transactions, invocations, clock);
    }

    @Bean
    WorkflowHttpCompletion workflowHttpCompletion(WorkflowHttpJobStore bindings, AsyncJobRepository jobs,
            WorkflowSignalService signals, WorkflowInstanceRepository instances, WorkflowGraphExecutionScheduler scheduler,
            Clock clock, PlatformTransactionManager transactionManager) {
        return new WorkflowHttpCompletion(bindings, jobs, signals, instances, scheduler, clock, transactionManager);
    }
}
