package io.saasforge.app.agent.workflow;

import io.saasforge.agent.adapter.asynctask.AgentRunAsyncJobSubmission;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.app.workflow.application.ScheduleWorkflowGraphExecutionCommand;
import io.saasforge.app.workflow.application.WorkflowGraphExecutionScheduler;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.runtime.WorkflowSignalService;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentWorkflowRunSignalHookTest {

    private static final Instant NOW = Instant.parse("2026-08-27T06:30:00Z");

    @ParameterizedTest
    @MethodSource("invalidWorkflowReferences")
    void rejectsNonCanonicalWorkflowReferencesBeforeWritingSignal(String field, Object value) {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        Map<String, Object> metadata = new LinkedHashMap<>(workflowMetadata());
        metadata.put(field, value);
        AsyncJob job = agentJob(AsyncJobStatus.SUCCEEDED, Map.of("runStatus", "SUCCEEDED"), metadata);

        assertThatThrownBy(() -> new AgentWorkflowRunSignalHook(signals, scheduler).onSucceeded(job))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(field);

        verifyNoInteractions(signals, scheduler);
    }

    @Test
    void consumesSignalOnlyForThePersistedWorkflowInstance() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        when(signals.consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:SUCCEEDED"))
                .thenReturn(workflowInstance(101L, 202L, 303L));

        new AgentWorkflowRunSignalHook(signals, scheduler).onSucceeded(
                agentJob(AsyncJobStatus.SUCCEEDED, Map.of("runStatus", "SUCCEEDED"), true));

        verify(signals).consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:SUCCEEDED");
        verify(scheduler).schedule(any());
    }

    @ParameterizedTest
    @MethodSource("mismatchedWorkflowInstances")
    void rejectsConsumedInstanceOutsideThePersistedJobIdentity(Long tenantId, Long sourceAppId, Long instanceId) {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        when(signals.consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:SUCCEEDED"))
                .thenReturn(workflowInstance(tenantId, sourceAppId, instanceId));

        assertThatThrownBy(() -> new AgentWorkflowRunSignalHook(signals, scheduler).onSucceeded(
                agentJob(AsyncJobStatus.SUCCEEDED, Map.of("runStatus", "SUCCEEDED"), true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("workflow instance identity");

        verify(scheduler, never()).schedule(any());
    }

    @ParameterizedTest
    @MethodSource("invalidResultRunReferences")
    void rejectsAResultRunReferenceThatDoesNotMatchTheAcceptedRun(Object resultRunId) {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);

        assertThatThrownBy(() -> new AgentWorkflowRunSignalHook(signals, scheduler).onSucceeded(
                agentJob(AsyncJobStatus.SUCCEEDED, Map.of("runId", resultRunId, "runStatus", "SUCCEEDED"), true)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("runId");

        verifyNoInteractions(signals, scheduler);
    }

    private static Stream<Arguments> invalidWorkflowReferences() {
        return Stream.of("workflowInstanceId", "workflowNodeRunId", "workflowAttemptNo")
                .flatMap(field -> Stream.of(303L, new BigDecimal("303.9"),
                                new BigInteger("18446744073709551919"), "0303", "+303", "0", "9223372036854775808")
                        .map(value -> Arguments.of(field, value)));
    }

    private static Stream<Arguments> mismatchedWorkflowInstances() {
        return Stream.of(Arguments.of(102L, 202L, 303L), Arguments.of(101L, 203L, 303L),
                Arguments.of(101L, 202L, 304L));
    }

    private static Stream<Object> invalidResultRunReferences() {
        return Stream.of(501L, "0501", "502");
    }

    private static WorkflowInstance workflowInstance(Long tenantId, Long sourceAppId, Long instanceId) {
        return new WorkflowInstance(tenantId, sourceAppId, instanceId, "kyc_review",
                io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE,
                null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64));
    }

    @Test
    void publishesWorkflowSignalWhenAgentRunJobSucceeds() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        when(signals.consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:SUCCEEDED"))
                .thenReturn(new WorkflowInstance(101L, 202L, 303L, "kyc_review", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64)));
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(
                AsyncJobStatus.SUCCEEDED,
                Map.of(
                        "runId", "501",
                        "runStatus", "SUCCEEDED",
                        "finalMessageId", "801",
                        "eventSequence", "9"
                ),
                true
        );

        hook.onSucceeded(job);

        ArgumentCaptor<WorkflowSignalMessage> messageCaptor = ArgumentCaptor.forClass(WorkflowSignalMessage.class);
        verify(signals).receiveSignal(messageCaptor.capture());
        WorkflowSignalMessage message = messageCaptor.getValue();
        assertThat(message.sourceAppId()).isEqualTo(202L);
        assertThat(message.tenantId()).isEqualTo(101L);
        assertThat(message.signalType()).isEqualTo("agent.run.completed");
        assertThat(message.correlationKey()).isEqualTo("501");
        assertThat(message.messageId()).isEqualTo("agent-run:501:async-job:601:SUCCEEDED");
        assertThat(message.occurredAt()).isEqualTo(NOW);
        assertThat(message.payload()).containsEntry("runId", "501")
                .containsEntry("runStatus", "SUCCEEDED")
                .containsEntry("finalMessageId", "801")
                .containsEntry("eventSequence", "9")
                .containsEntry("asyncJobId", "601");

        ArgumentCaptor<ScheduleWorkflowGraphExecutionCommand> scheduleCaptor =
                ArgumentCaptor.forClass(ScheduleWorkflowGraphExecutionCommand.class);
        verify(scheduler).schedule(scheduleCaptor.capture());
        ScheduleWorkflowGraphExecutionCommand schedule = scheduleCaptor.getValue();
        assertThat(schedule.tenantId()).isEqualTo(101L);
        assertThat(schedule.sourceAppId()).isEqualTo(202L);
        assertThat(schedule.workflowInstanceId()).isEqualTo(303L);
        assertThat(schedule.triggerReason()).isEqualTo("AGENT_RUN_SIGNAL_CONSUMED");
        assertThat(schedule.triggerKey()).isEqualTo("agent-run:501:async-job:601:SUCCEEDED");
        assertThat(schedule.requestedByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(schedule.requestedById()).isEqualTo(31L);
    }

    @Test
    void preservesSystemRequesterWithoutInventingAnIdAndRecordsSourceJob() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        when(signals.consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:SUCCEEDED"))
                .thenReturn(new WorkflowInstance(101L, 202L, 303L, "kyc_review", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64)));
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(AsyncJobStatus.SUCCEEDED, Map.of("runStatus", "SUCCEEDED"),
                workflowMetadata(), new AsyncJobRequester(PrincipalType.SYSTEM, null));

        hook.onSucceeded(job);

        ArgumentCaptor<ScheduleWorkflowGraphExecutionCommand> command =
                ArgumentCaptor.forClass(ScheduleWorkflowGraphExecutionCommand.class);
        verify(scheduler).schedule(command.capture());
        assertThat(command.getValue().requestedByType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(command.getValue().requestedById()).isNull();
        assertThat(command.getValue().executionReference()).isEqualTo("async-job:601");
    }

    @Test
    void ignoresStandaloneAgentRunJobsBeforeWritingWorkflowSignals() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(
                AsyncJobStatus.SUCCEEDED,
                Map.of("runId", "501", "runStatus", "SUCCEEDED"),
                false
        );

        hook.onSucceeded(job);

        verify(signals, never()).receiveSignal(any());
        verify(signals, never()).consumeSignal(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString()
        );
        verify(scheduler, never()).schedule(any());
    }

    @Test
    void propagatesWorkflowSignalFailureForWorkflowOriginAgentJobs() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        doThrow(new IllegalStateException("workflow signal store unavailable"))
                .when(signals)
                .receiveSignal(any());
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(
                AsyncJobStatus.SUCCEEDED,
                Map.of("runId", "501", "runStatus", "SUCCEEDED"),
                true
        );

        assertThatThrownBy(() -> hook.onSucceeded(job))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("workflow signal store unavailable");

        verify(scheduler, never()).schedule(any());
    }

    @Test
    void rejectsMalformedWorkflowOriginMetadataWithoutWritingSignal() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(
                AsyncJobStatus.SUCCEEDED,
                Map.of("runId", "501", "runStatus", "SUCCEEDED"),
                Map.of(
                        "origin", "WORKFLOW",
                        "workflowInstanceId", "303",
                        "workflowNodeRunId", "404",
                        "workflowAttemptNo", "1"
                )
        );

        assertThatThrownBy(() -> hook.onSucceeded(job))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workflowNodeKey");

        verify(signals, never()).receiveSignal(any());
        verify(scheduler, never()).schedule(any());
    }

    @Test
    void publishesWorkflowSignalWhenWorkflowOriginAgentRunJobIsCancelled() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        when(signals.consumeSignal(101L, 303L, "agent.run.completed", "501", "agent-run:501:async-job:601:CANCELLED"))
                .thenReturn(new WorkflowInstance(101L, 202L, 303L, "kyc_review", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64)));
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = agentJob(AsyncJobStatus.CANCELLED, Map.of(), true);

        hook.onCancelled(job);

        ArgumentCaptor<WorkflowSignalMessage> messageCaptor = ArgumentCaptor.forClass(WorkflowSignalMessage.class);
        verify(signals).receiveSignal(messageCaptor.capture());
        WorkflowSignalMessage message = messageCaptor.getValue();
        assertThat(message.signalType()).isEqualTo("agent.run.completed");
        assertThat(message.correlationKey()).isEqualTo("501");
        assertThat(message.messageId()).isEqualTo("agent-run:501:async-job:601:CANCELLED");
        assertThat(message.payload()).containsEntry("runId", "501")
                .containsEntry("runStatus", "CANCELLED")
                .containsEntry("asyncJobStatus", "CANCELLED");
        verify(scheduler).schedule(any());
    }

    @Test
    void ignoresNonAgentAsyncJobs() {
        WorkflowSignalService signals = mock(WorkflowSignalService.class);
        WorkflowGraphExecutionScheduler scheduler = mock(WorkflowGraphExecutionScheduler.class);
        AgentWorkflowRunSignalHook hook = new AgentWorkflowRunSignalHook(signals, scheduler);
        AsyncJob job = AsyncJob.rehydrate(
                101L,
                202L,
                602L,
                new AsyncJobRequester(PrincipalType.SYS_USER, 31L),
                "file.parse",
                "FILE",
                "9001",
                Map.of("runId", "501"),
                3,
                "file:9001",
                AsyncJobTriggerMode.THREAD,
                0,
                NOW.plusSeconds(600),
                "trace-1",
                NOW.minusSeconds(60),
                List.of(),
                AsyncJobStatus.SUCCEEDED,
                1,
                100,
                "",
                Map.of("runId", "501"),
                null,
                NOW.minusSeconds(60),
                NOW.minusSeconds(30),
                NOW,
                NOW,
                2
        );

        hook.onSucceeded(job);

        verify(signals, never()).receiveSignal(any());
        verify(scheduler, never()).schedule(any());
    }

    private static AsyncJob agentJob(
            AsyncJobStatus status,
            Map<String, Object> resultPayload,
            boolean workflowOrigin
    ) {
        return agentJob(status, resultPayload, workflowOrigin ? workflowMetadata() : Map.of());
    }

    private static AsyncJob agentJob(
            AsyncJobStatus status,
            Map<String, Object> resultPayload,
            Map<String, Object> metadata
    ) {
        return agentJob(status, resultPayload, metadata, new AsyncJobRequester(PrincipalType.SYS_USER, 31L));
    }

    private static AsyncJob agentJob(
            AsyncJobStatus status,
            Map<String, Object> resultPayload,
            Map<String, Object> metadata,
            AsyncJobRequester requester
    ) {
        return AsyncJob.rehydrate(
                101L,
                202L,
                601L,
                requester,
                AgentRunJobConstants.JOB_TYPE,
                AgentRunJobConstants.BIZ_TYPE,
                "501",
                metadata.isEmpty()
                        ? AgentRunAsyncJobSubmission.payloadFor(501L)
                        : AgentRunAsyncJobSubmission.payloadFor(501L, metadata),
                3,
                AgentRunAsyncJobSubmission.idempotencyKeyFor(501L),
                AsyncJobTriggerMode.THREAD,
                0,
                NOW.plusSeconds(600),
                "trace-1",
                NOW.minusSeconds(60),
                List.of(),
                status,
                1,
                100,
                "",
                resultPayload,
                null,
                NOW.minusSeconds(60),
                NOW.minusSeconds(30),
                NOW,
                NOW,
                2
        );
    }

    private static Map<String, Object> workflowMetadata() {
        return Map.of(
                "origin", "WORKFLOW",
                "workflowInstanceId", "303",
                "workflowNodeRunId", "404",
                "workflowNodeKey", "agent_review",
                "workflowAttemptNo", "1"
        );
    }
}
