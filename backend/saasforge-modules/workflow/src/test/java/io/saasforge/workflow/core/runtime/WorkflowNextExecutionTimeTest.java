package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNextExecutionTimeTest {
    private static final Instant NOW = Instant.parse("2026-09-07T00:00:00Z");
    private final InMemoryWorkflowGraphRunRepository repository = new InMemoryWorkflowGraphRunRepository();

    @Test
    void remainingAutomaticNodesContinueWhileFormAndJoinRequireTheirOwnInputs() {
        repository.insertNodeRun(node(1L, WorkflowNodeType.FORM, WorkflowNodeRunStatus.READY, null));
        repository.insertNodeRun(node(2L, WorkflowNodeType.JOIN, WorkflowNodeRunStatus.READY, null));
        assertThat(repository.findNextWakeupAt(31L, 101L)).isEmpty();
        repository.insertNodeRun(node(3L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.READY, null));
        assertThat(repository.findNextWakeupAt(31L, 101L)).contains(NOW);
        assertThat(repository.findNextWakeupAt(32L, 101L)).isEmpty();
    }

    @Test
    void futureWaitAndRetryUseTheEarliestPersistedDeadline() {
        repository.insertNodeRun(node(1L, WorkflowNodeType.WAIT, WorkflowNodeRunStatus.WAITING_SIGNAL, NOW.plusSeconds(60)));
        repository.insertNodeRun(node(2L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.RETRY_SCHEDULED, NOW.plusSeconds(30)));
        assertThat(repository.findNextWakeupAt(31L, 101L)).contains(NOW.plusSeconds(30));
    }

    @Test
    void runningAttemptSchedulesItsExplicitLease() {
        repository.insertNodeRun(node(1L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.RUNNING, null));
        repository.insertAttempt(new WorkflowNodeAttempt(5L,
                31L,
                101L,
                1L,
                1,
                WorkflowNodeAttemptStatus.RUNNING,
                "TOOL",
                null,
                "digest",
                "attempt:1",
                null,
                null,
                1L,
                NOW.plusSeconds(300),
                NOW,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                NOW,
                NOW,
                0));
        assertThat(repository.findNextWakeupAt(31L, 101L)).contains(NOW.plusSeconds(300));
    }

    @Test
    void supersededRunningAttemptsCannotKeepSchedulingAnAlreadySettledNode() {
        repository.insertNodeRun(node(1L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.RUNNING, null));
        repository.insertAttempt(attempt(5L, 1, NOW.minusSeconds(60)));
        repository.insertAttempt(attempt(6L, 2, NOW.plusSeconds(60)));
        assertThat(repository.findNextWakeupAt(31L, 101L)).contains(NOW.plusSeconds(60));
        repository.updateNodeRun(node(1L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.SUCCEEDED, null));
        assertThat(repository.findNextWakeupAt(31L, 101L)).isEmpty();
    }

    private WorkflowNodeAttempt attempt(Long id, int number, Instant lease) {
        return new WorkflowNodeAttempt(id,
                31L,
                101L,
                1L,
                number,
                WorkflowNodeAttemptStatus.RUNNING,
                "TOOL",
                null,
                "digest",
                "attempt:" + number,
                null,
                null,
                1L,
                lease,
                NOW,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                NOW,
                NOW,
                0);
    }

    @Test
    void executionTimeRequiresThePersistedAppAndTenantAndStopsAtTerminalState() {
        var instances = new InMemoryWorkflowInstanceRepository();
        var engine = new GraphWorkflowEngine(new InMemoryWorkflowTemplateRepository(),
                instances,
                repository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                () -> 1000L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new WorkflowPublishedReleaseLoader(new InMemoryWorkflowTemplateRepository(), WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        instances.save(instance(101L, 22L, WorkflowInstanceStatus.ACTIVE));
        instances.save(instance(102L, 23L, WorkflowInstanceStatus.ACTIVE));
        repository.insertNodeRun(node(1L, WorkflowNodeType.TOOL, WorkflowNodeRunStatus.READY, null));
        assertThat(engine.nextExecutionAt(22L, 31L, 101L)).contains(NOW);
        assertThat(engine.nextExecutionAt(23L, 31L, 102L)).isEmpty();
        assertThatThrownBy(() -> engine.nextExecutionAt(23L, 31L, 101L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.nextExecutionAt(22L, 32L, 101L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.nextExecutionAt(null, 31L, 101L)).isInstanceOf(NullPointerException.class);
        instances.save(instance(101L, 22L, WorkflowInstanceStatus.COMPLETED));
        assertThat(engine.nextExecutionAt(22L, 31L, 101L)).isEmpty();
    }

    private WorkflowInstance instance(Long id, Long app, WorkflowInstanceStatus status) {
        return new WorkflowInstance(31L, app, id, "flow", WorkflowFlowMode.GRAPH, 1, status, null, null, null, null, null, 0, 1L, "sha256:" + "a".repeat(64));
    }

    private WorkflowNodeRun node(Long id, WorkflowNodeType type, WorkflowNodeRunStatus status, Instant deadline) {
        return new WorkflowNodeRun(id, 31L, 101L, "node-" + id, type, "root", 0, "root", null, null, status,
                Map.of(), Map.of(), List.of(), status == WorkflowNodeRunStatus.RETRY_SCHEDULED
                        ? Map.of("retryAfter", deadline.toString()) : Map.of(), Map.of(), null, null, null, null, deadline,
                null, null, null, NOW, NOW, 0);
    }
}
