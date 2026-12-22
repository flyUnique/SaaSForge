package io.saasforge.app.workflow.application;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AsyncTaskWorkflowGraphExecutionSchedulerTest {

    @Test
    void submitsThreadTriggeredExecuteReadyJobWithTrustedScopeAndRequester() {
        AsyncJobService jobService = mock(AsyncJobService.class);
        AsyncTaskWorkflowGraphExecutionScheduler scheduler = new AsyncTaskWorkflowGraphExecutionScheduler(jobService);

        scheduler.schedule(new ScheduleWorkflowGraphExecutionCommand(
                2L,
                1L,
                8001L,
                "FORM_SUBMITTED",
                "form:9001:1",
                PrincipalType.SYS_USER,
                1001L
        ));

        ArgumentCaptor<SubmitAsyncJobCommand> command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        ArgumentCaptor<AsyncJobRequester> requester = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(jobService).submitOrGet(command.capture(), requester.capture());
        assertThat(command.getValue().tenantId()).isEqualTo(2L);
        assertThat(command.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(command.getValue().jobType()).isEqualTo("workflow_graph_execute_ready");
        assertThat(command.getValue().bizType()).isEqualTo("workflow_run");
        assertThat(command.getValue().bizId()).isEqualTo("8001");
        assertThat(command.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(command.getValue().maxAttempts()).isEqualTo(3);
        assertThat(command.getValue().timeout()).isEqualTo(Duration.ofMinutes(10));
        assertThat(command.getValue().retryOnTimeout()).isTrue();
        assertThat(command.getValue().nextRunAt()).isNull();
        assertThat(command.getValue().payload())
                .containsEntry("workflowInstanceId", "8001")
                .containsEntry("maxExecutions", 50)
                .containsEntry("triggerReason", "FORM_SUBMITTED")
                .containsEntry("triggerKey", "form:9001:1");
        assertThat(command.getValue().idempotencyKey()).startsWith("workflow-graph-exec:2:1:8001:");
        assertThat(command.getValue().idempotencyKey().length()).isLessThanOrEqualTo(192);
        assertThat(requester.getValue().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(requester.getValue().actorId()).isEqualTo(1001L);
    }

    @Test
    void delayedExecutionRecordsTechnicalSourceWithoutInventingAnActor() {
        AsyncJobService service = mock(AsyncJobService.class);
        new AsyncTaskWorkflowGraphExecutionScheduler(service).schedule(new ScheduleWorkflowGraphExecutionCommand(
                31L, 22L, 101L, "SIGNAL_CONSUMED", "signal:900", PrincipalType.SYSTEM, null,
                "async-job:501", Instant.parse("2026-09-08T00:00:00Z")));
        var command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        var requester = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(service).submitOrGet(command.capture(), requester.capture());
        assertThat(command.getValue().payload()).containsEntry("executionReference", "async-job:501");
        assertThat(command.getValue().nextRunAt()).isEqualTo(Instant.parse("2026-09-08T00:00:00Z"));
        assertThat(command.getValue().retryOnTimeout()).isTrue();
        assertThat(requester.getValue().actorId()).isNull();
    }
}
