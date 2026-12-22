package io.saasforge.app.agent.workflow;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobSubmission;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.app.agent.config.AgentWorkflowSignalAutoConfiguration;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowRuntimeTransactions;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Proves the production hook's commit boundary using real PostgreSQL writes at each port. */
@Testcontainers(disabledWithoutDocker = true)
class AgentWorkflowRunSignalHookTransactionTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private JdbcTemplate jdbc;
    private WorkflowRuntimeTransactions transactions;

    @BeforeEach
    void createTransactionalStores() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        transactions = new SpringWorkflowRuntimeTransactions(new DataSourceTransactionManager(dataSource));
        jdbc.execute("create table if not exists signal_hook_signal (message_id text primary key, consumed boolean not null)");
        jdbc.execute("create table if not exists signal_hook_successor (instance_id bigint primary key)");
        jdbc.execute("truncate signal_hook_signal, signal_hook_successor");
    }

    @Test
    void rollsBackReceivedAndConsumedSignalWhenSuccessorSubmissionFails() {
        runner(true).run(context -> {
            assertThat(context).hasNotFailed();
            AgentWorkflowRunSignalHook hook = context.getBean(AgentWorkflowRunSignalHook.class);

            assertThatThrownBy(() -> hook.onSucceeded(completedJob()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("successor submission failed");

            assertThat(jdbc.queryForObject("select count(*) from signal_hook_signal", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from signal_hook_successor", Long.class)).isZero();
        });
    }

    @Test
    void commitsConsumedSignalAndSuccessorTogetherWhenSubmissionSucceeds() {
        runner(false).run(context -> {
            assertThat(context).hasNotFailed();
            context.getBean(AgentWorkflowRunSignalHook.class).onSucceeded(completedJob());

            assertThat(jdbc.queryForObject("select consumed from signal_hook_signal", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("select instance_id from signal_hook_successor", Long.class)).isEqualTo(303L);
        });
    }

    @Test
    void rollsBackSignalConsumptionWhenTheReturnedInstanceBelongsToAnotherApp() {
        runner(false, 203L).run(context -> {
            assertThat(context).hasNotFailed();

            assertThatThrownBy(() -> context.getBean(AgentWorkflowRunSignalHook.class).onSucceeded(completedJob()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("workflow instance identity");

            assertThat(jdbc.queryForObject("select count(*) from signal_hook_signal", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from signal_hook_successor", Long.class)).isZero();
        });
    }

    private ApplicationContextRunner runner(boolean failSubmission) {
        return runner(failSubmission, 202L);
    }

    private ApplicationContextRunner runner(boolean failSubmission, Long instanceSourceAppId) {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        doAnswer(invocation -> {
            jdbc.update("insert into signal_hook_signal(message_id, consumed) values ('agent-run:501', false)");
            return null;
        }).when(signals).receiveSignal(any());
        when(signals.consumeSignal(anyLong(), anyLong(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            jdbc.update("update signal_hook_signal set consumed = true where message_id = 'agent-run:501'");
            return new WorkflowInstance(101L, instanceSourceAppId, 303L, "workflow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64));
        });
        doAnswer(invocation -> {
            jdbc.update("insert into signal_hook_successor(instance_id) values (303)");
            if (failSubmission) {
                throw new IllegalStateException("successor submission failed");
            }
            return null;
        }).when(scheduler).schedule(any());
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentWorkflowSignalAutoConfiguration.class))

                .withBean(WorkflowSignalService.class, () -> signals)
                .withBean(WorkflowGraphExecutionScheduler.class, () -> scheduler)
                .withBean(WorkflowRuntimeTransactions.class, () -> transactions);
    }

    private static AsyncJob completedJob() {
        Instant now = Instant.parse("2026-09-07T06:00:00Z");
        return AsyncJob.rehydrate(101L, 202L, 601L, new AsyncJobRequester(PrincipalType.SYS_USER, 31L),
                AgentRunJobConstants.JOB_TYPE, AgentRunJobConstants.BIZ_TYPE, "501",
                AgentRunAsyncJobSubmission.payloadFor(501L, Map.of("origin", "WORKFLOW",
                        "workflowInstanceId", "303", "workflowNodeRunId", "404",
                        "workflowNodeKey", "agent", "workflowAttemptNo", "1")),
                3, AgentRunAsyncJobSubmission.idempotencyKeyFor(501L), AsyncJobTriggerMode.THREAD,
                0, now.plusSeconds(600), "trace-signal-transaction", now.minusSeconds(60), List.of(),
                AsyncJobStatus.SUCCEEDED, 1, 100, "", Map.of("runStatus", "SUCCEEDED"), null,
                now.minusSeconds(60), now.minusSeconds(30), now, now, 2);
    }
}
