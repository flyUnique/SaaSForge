package io.saasforge.app.workflow.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.runtime.ExecuteReadyGraphNodesCommand;
import io.saasforge.workflow.core.runtime.ExpireDueWorkflowApprovalsCommand;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.RescheduleDueGraphRetriesCommand;
import io.saasforge.workflow.core.runtime.WorkflowRuntimeException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WorkflowGraphExecuteReadyAsyncJobHandlerTest {

    @Test
    void persistedControlFailureStopsGenericJobWithoutRetryingForever() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        var template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(1L);
        when(engine.templateForRun(2L, 8001L)).thenReturn(template);
        when(engine.terminalFailureCode(1L, 2L, 8001L)).thenReturn(Optional.of("WORKFLOW_LOOP_BUDGET_EXCEEDED"));
        AsyncJobResult result = new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(Map.of("workflowInstanceId", "8001", "maxExecutions", 50)));
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("WORKFLOW_LOOP_BUDGET_EXCEEDED");
    }

    @Test
    void schedulesTheSameJobForRemainingWorkAndFutureDeadlines() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        var template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(1L);
        when(engine.templateForRun(2L, 8001L)).thenReturn(template);
        Instant deadline = Instant.parse("2026-09-08T00:00:00Z");
        when(engine.nextExecutionAt(1L, 2L, 8001L)).thenReturn(Optional.of(deadline));
        var result = new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(Map.of("workflowInstanceId", "8001", "maxExecutions", 50)));
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.RESCHEDULE);
        assertThat(result.nextRunAt()).isEqualTo(deadline);
        assertThat(result.resultPayload()).containsEntry("workflowInstanceId", "8001");
    }

    @Test
    void doesNotKeepAnOuterTransactionAcrossExternalExecution() throws Exception {
        var attributes = new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()
                .getTransactionAttribute(WorkflowGraphExecuteReadyAsyncJobHandler.class.getMethod("handle", AsyncJob.class),
                        WorkflowGraphExecuteReadyAsyncJobHandler.class);
        assertThat(attributes).isNull();
    }

    @Test
    void reschedulesDueRetriesBeforeExecutingReadyNodes() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        io.saasforge.workflow.core.WorkflowTemplate template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(1L);
        when(engine.templateForRun(2L, 8001L)).thenReturn(template);
        when(engine.rescheduleDueRetries(org.mockito.ArgumentMatchers.any())).thenReturn(2);
        when(engine.expireDueApprovals(org.mockito.ArgumentMatchers.any())).thenReturn(1);
        when(engine.executeReadyNodes(org.mockito.ArgumentMatchers.any())).thenReturn(3);
        WorkflowGraphExecuteReadyAsyncJobHandler handler = new WorkflowGraphExecuteReadyAsyncJobHandler(engine);

        AsyncJobResult result = handler.handle(job(Map.of(
                "workflowInstanceId", "8001",
                "maxExecutions", 50
        )));

        ArgumentCaptor<RescheduleDueGraphRetriesCommand> retryCommand =
                ArgumentCaptor.forClass(RescheduleDueGraphRetriesCommand.class);
        ArgumentCaptor<ExpireDueWorkflowApprovalsCommand> approvalCommand =
                ArgumentCaptor.forClass(ExpireDueWorkflowApprovalsCommand.class);
        ArgumentCaptor<ExecuteReadyGraphNodesCommand> readyCommand =
                ArgumentCaptor.forClass(ExecuteReadyGraphNodesCommand.class);
        verify(engine).rescheduleDueRetries(retryCommand.capture());
        verify(engine).expireDueApprovals(approvalCommand.capture());
        verify(engine).executeReadyNodes(readyCommand.capture());
        assertThat(retryCommand.getValue().tenantId()).isEqualTo(2L);
        assertThat(retryCommand.getValue().workflowInstanceId()).isEqualTo(8001L);
        assertThat(retryCommand.getValue().maxNodeRuns()).isEqualTo(50);
        assertThat(approvalCommand.getValue().tenantId()).isEqualTo(2L);
        assertThat(approvalCommand.getValue().workflowInstanceId()).isEqualTo(8001L);
        assertThat(approvalCommand.getValue().maxTasks()).isEqualTo(50);
        assertThat(readyCommand.getValue().tenantId()).isEqualTo(2L);
        assertThat(readyCommand.getValue().workflowInstanceId()).isEqualTo(8001L);
        assertThat(readyCommand.getValue().maxExecutions()).isEqualTo(50);
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload())
                .containsEntry("workflowInstanceId", "8001")
                .containsEntry("rescheduledRetryCount", 2)
                .containsEntry("expiredApprovalCount", 1)
                .containsEntry("executedNodeCount", 3);
    }

    @Test
    void rejectsPersistedJobAppMismatchBeforeAnyExecution() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        io.saasforge.workflow.core.WorkflowTemplate template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(99L);
        when(engine.templateForRun(2L, 8001L)).thenReturn(template);
        AsyncJobResult result = new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(Map.of("workflowInstanceId", "8001", "maxExecutions", 50)));
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        org.mockito.Mockito.verify(engine, org.mockito.Mockito.never()).executeReadyNodes(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void rejectsPayloadWhenWorkflowInstanceIdDoesNotMatchBizId() {
        WorkflowGraphExecuteReadyAsyncJobHandler handler =
                new WorkflowGraphExecuteReadyAsyncJobHandler(mock(GraphWorkflowEngine.class));

        AsyncJobResult result = handler.handle(job(Map.of(
                "workflowInstanceId", "9999",
                "maxExecutions", 50
        )));

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("WORKFLOW_GRAPH_JOB_PAYLOAD_INVALID");
    }

    @Test
    void unavailableExecutorBecomesPermanentVisibleFailureInsteadOfSuccessfulReschedule() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        var template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(1L);
        when(engine.templateForRun(2L, 8001L)).thenReturn(template);
        WorkflowRuntimeException unavailable = WorkflowRuntimeException.executorUnavailable();
        when(engine.executeReadyNodes(org.mockito.ArgumentMatchers.any())).thenThrow(unavailable);
        AsyncJobResult result = new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(Map.of("workflowInstanceId", "8001", "maxExecutions", 50)));
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("WORKFLOW_EXECUTOR_UNAVAILABLE");
        verify(engine, org.mockito.Mockito.never()).nextExecutionAt(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void otherWorkflowRuntimeFailuresStillPropagateToGenericRetryHandling() {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        WorkflowRuntimeException failure = WorkflowRuntimeException.templateReleaseInvalid();
        when(engine.templateForRun(2L, 8001L)).thenThrow(failure);
        assertThatThrownBy(() -> new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(Map.of("workflowInstanceId", "8001", "maxExecutions", 50))))
                .isSameAs(failure);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidCurrentPayloads")
    void rejectsNonCurrentPayloadBeforeReadingOrAdvancingGraph(Map<String, Object> payload) {
        GraphWorkflowEngine engine = mock(GraphWorkflowEngine.class);
        var template = mock(io.saasforge.workflow.core.WorkflowTemplate.class);
        when(template.appId()).thenReturn(1L);
        when(engine.templateForRun(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(template);
        var result = new WorkflowGraphExecuteReadyAsyncJobHandler(engine).handle(job(payload));
        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("WORKFLOW_GRAPH_JOB_PAYLOAD_INVALID");
        org.mockito.Mockito.verifyNoInteractions(engine);
    }

    static java.util.stream.Stream<Map<String, Object>> invalidCurrentPayloads() {
        var ids = java.util.stream.Stream.of(8001L, 8001.9, "08001", "+8001", " 8001", "0", "-1",
                "9223372036854775808").map(id -> Map.<String, Object>of("workflowInstanceId", id, "maxExecutions", 50));
        var limits = java.util.stream.Stream.of("50", 50.9, 50L, 0, 101)
                .map(limit -> Map.<String, Object>of("workflowInstanceId", "8001", "maxExecutions", limit));
        return java.util.stream.Stream.concat(java.util.stream.Stream.concat(ids, limits),
                java.util.stream.Stream.of(Map.of("maxExecutions", 50), Map.of("workflowInstanceId", "8001")));
    }

    private AsyncJob job(Map<String, Object> payload) {
        return AsyncJob.create(
                2L,
                1L,
                7001L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 1001L),
                AsyncTaskWorkflowGraphExecutionScheduler.JOB_TYPE,
                AsyncTaskWorkflowGraphExecutionScheduler.BIZ_TYPE,
                "8001",
                payload,
                3,
                "workflow-graph-exec-test",
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-workflow-graph",
                Instant.parse("2026-08-26T02:00:00Z")
        );
    }
}
