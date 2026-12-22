package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphWorkflowControlContinuationTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-09-08T10:00:00Z"), ZoneOffset.UTC);
    private final InMemoryWorkflowTemplateRepository templates = new InMemoryWorkflowTemplateRepository();
    private final InMemoryWorkflowInstanceRepository instances = new InMemoryWorkflowInstanceRepository();
    private final InMemoryWorkflowGraphRunRepository runs = new InMemoryWorkflowGraphRunRepository();
    private final AtomicLong ids = new AtomicLong(8000L);

    @Test
    void pureNativeLoopContinuesBeyondOneBatchAfterEngineRestartWithoutExecutorAttempts() {
        publishLoop(11L);
        TestWorkflowPortSelector decisions = (node, input, ports) -> node.equals("loop")
                ? List.of(runs.findNodeRuns(101L, 8001L).stream().filter(run -> run.nodeKey().equals("body")).count() < 150
                        ? "body" : "done") : ports;
        WorkflowInstance instance = engine(decisions).start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("carry", 42)));
        WorkflowToken pending = pending(instance).getFirst();
        assertThat(pending.consumedAt()).isNull();
        assertThat(pending.iterationPath()).isEqualTo(runs.findNodeRun(101L, instance.instanceId(), pending.sourceNodeRunId())
                .orElseThrow().iterationPath());
        assertThat(engine(decisions).nextExecutionAt(11L, 101L, instance.instanceId())).contains(clock.instant());
        GraphWorkflowEngine restarted = engine(decisions);
        for (int batch = 0; batch < 5 && state(instance) == WorkflowInstanceStatus.ACTIVE; batch++) {
            assertThat(restarted.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 1))).isZero();
        }
        assertThat(state(instance)).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(pending(instance)).isEmpty();
        assertThat(runs.findTokens(101L, instance.instanceId())).filteredOn(token -> token.id().equals(pending.id()))
                .singleElement().satisfies(token -> {
                    assertThat(token.status()).isEqualTo("CONSUMED");
                    assertThat(token.tokenKey()).isEqualTo(pending.tokenKey());
                    assertThat(token.createdAt()).isEqualTo(pending.createdAt());
                });
        assertThat(runs.findNodeRuns(101L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("body")).hasSize(150);
        assertThat(runs.findNodeRuns(101L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("end"))
                .singleElement().satisfies(run -> assertThat(run.outputRefs()).containsEntry("carry", 42));
        assertThat(runs.findAttempts(101L, instance.instanceId())).isEmpty();
        assertThat(restarted.nextExecutionAt(11L, 101L, instance.instanceId())).isEmpty();
    }

    @Test
    void alwaysTrueLoopFailsAtDeclaredBudgetAfterSeveralBatchesAndStopsWakeups() {
        publishLoop(11L);
        GraphWorkflowEngine engine = engine((node, input, ports) -> node.equals("loop") ? List.of("body") : ports);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        for (int batch = 0; batch < 6 && engine.terminalFailureCode(11L, 101L, instance.instanceId()).isEmpty(); batch++) {
            engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 1));
        }
        assertThat(engine.terminalFailureCode(11L, 101L, instance.instanceId())).contains("WORKFLOW_LOOP_BUDGET_EXCEEDED");
        assertThat(runs.findNodeRuns(101L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("body")).hasSize(200);
        assertThat(engine.nextExecutionAt(11L, 101L, instance.instanceId())).isEmpty();
    }

    @Test
    void exactlyOneHundredTransitionsCompleteWithoutSpuriousPendingWork() {
        List<WorkflowNodeTemplate> nodes = new ArrayList<>();
        List<WorkflowGraphEdge> edges = new ArrayList<>();
        nodes.add(node("start", WorkflowNodeType.START));
        for (int index = 1; index <= 100; index++) {
            String key = index == 100 ? "end" : "control" + index;
            nodes.add(node(key, index == 100 ? WorkflowNodeType.END : WorkflowNodeType.CONDITION));
            edges.add(edge("edge" + index, index == 1 ? "start" : "control" + (index - 1), "ok", key));
        }
        publish(11L, nodes, edges);
        GraphWorkflowEngine engine = engine((node, input, ports) -> ports);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        assertThat(state(instance)).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findTokens(101L, instance.instanceId())).hasSize(100);
        assertThat(pending(instance)).isEmpty();
        assertThat(engine.nextExecutionAt(11L, 101L, instance.instanceId())).isEmpty();
    }

    @Test
    void forkAndJoinProgressWithBudgetOneAndReplayDoesNotDuplicateArrivalsOrTokens() {
        publish(11L, List.of(node("start", WorkflowNodeType.START), node("gate", WorkflowNodeType.FORM),
                node("fork", WorkflowNodeType.FORK), node("left", WorkflowNodeType.CONDITION),
                node("right", WorkflowNodeType.CONDITION), node("join", WorkflowNodeType.JOIN), node("end", WorkflowNodeType.END)),
                List.of(edge("a", "start", "ok", "gate"), edge("b", "gate", "ok", "fork"),
                        edge("c", "fork", "left", "left"), edge("d", "fork", "right", "right"),
                        edge("e", "left", "ok", "join"), edge("f", "right", "ok", "join"), edge("g", "join", "ok", "end")));
        GraphWorkflowEngine engine = engine((node, input, ports) -> ports);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        WorkflowNodeRun gate = runs.findNodeRuns(101L, instance.instanceId()).stream().filter(run -> run.nodeKey().equals("gate")).findFirst().orElseThrow();
        runs.updateNodeRun(succeeded(gate));
        for (int batch = 0; batch < 6; batch++) {
            long consumed = runs.findTokens(101L, instance.instanceId()).stream().filter(token -> token.status().equals("CONSUMED")).count();
            engine.advanceControls(101L, instance.instanceId(), 1);
            assertThat(runs.findTokens(101L, instance.instanceId()).stream().filter(token -> token.status().equals("CONSUMED")).count())
                    .isEqualTo(consumed + 1);
            if (batch < 5) { assertThat(pending(instance)).hasSize(1); }
        }
        assertThat(state(instance)).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findJoinArrivals(101L, instance.instanceId(), "join:root")).hasSize(2);
        assertThat(runs.findTokens(101L, instance.instanceId())).hasSize(7);
        assertThat(pending(instance)).isEmpty();
        engine.advanceControls(101L, instance.instanceId(), 1);
        assertThat(runs.findTokens(101L, instance.instanceId())).hasSize(7);
        assertThat(runs.findJoinArrivals(101L, instance.instanceId(), "join:root")).hasSize(2);
    }

    @Test
    void replayConsumesStalePendingWhenTargetAlreadyExistsWithoutDuplicatingActivation() {
        publish(11L, List.of(node("start", WorkflowNodeType.START), node("gate", WorkflowNodeType.FORM),
                node("end", WorkflowNodeType.END)), List.of(edge("a", "start", "ok", "gate"), edge("b", "gate", "ok", "end")));
        GraphWorkflowEngine engine = engine((node, input, ports) -> ports);
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        WorkflowToken consumed = runs.findTokens(101L, instance.instanceId()).getFirst();
        runs.insertToken(new WorkflowToken(consumed.id(), consumed.tenantId(), consumed.workflowInstanceId(), consumed.tokenKey(),
                consumed.sourceNodeRunId(), consumed.sourceNodeKey(), consumed.sourcePort(), consumed.targetNodeKey(),
                consumed.branchGroupKey(), consumed.joinEpoch(), consumed.iterationNo(), consumed.iterationPath(), "PENDING",
                consumed.payloadRefs(), consumed.createdAt(), null));
        assertThat(engine.nextExecutionAt(11L, 101L, instance.instanceId())).contains(clock.instant());
        engine.advanceControls(101L, instance.instanceId(), 1);
        assertThat(runs.findNodeRuns(101L, instance.instanceId())).hasSize(2);
        assertThat(runs.findTokens(101L, instance.instanceId())).containsExactly(consumed);
        assertThat(engine.nextExecutionAt(11L, 101L, instance.instanceId())).isEmpty();
    }

    @Test
    void pendingWakeupsAndCancellationStayWithinTrustedAppAndInstance() {
        publishLoop(11L);
        publishLoop(22L);
        GraphWorkflowEngine engine = engine((node, input, ports) -> node.equals("loop") ? List.of("body") : ports);
        WorkflowInstance first = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        WorkflowInstance second = engine.start(new StartGraphWorkflowCommand(22L, 101L, "flow", Map.of()));
        assertThatThrownBy(() -> engine.nextExecutionAt(22L, 101L, first.instanceId())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.cancel(22L, 101L, first.instanceId(), "SYSTEM", null)).isInstanceOf(IllegalStateException.class);
        assertThat(pending(first)).hasSize(1);
        assertThat(pending(second)).hasSize(1);
        engine.cancel(11L, 101L, first.instanceId(), "SYSTEM", null);
        assertThat(pending(first)).isEmpty();
        assertThat(runs.findTokens(101L, first.instanceId())).filteredOn(token -> token.status().equals("CANCELLED")).hasSize(1);
        assertThat(engine.nextExecutionAt(11L, 101L, first.instanceId())).isEmpty();
        assertThat(engine.nextExecutionAt(22L, 101L, second.instanceId())).contains(clock.instant());
        assertThat(pending(second)).hasSize(1);
        assertThat(runs.findNextWakeupAt(202L, second.instanceId())).isEmpty();
    }

    private void publishLoop(Long appId) {
        publish(appId, List.of(node("start", WorkflowNodeType.START),
                WorkflowPublishedReleaseFixtures.node("loop", WorkflowNodeType.LOOP, Map.of("maxIterations", 200)),
                node("body", WorkflowNodeType.CONDITION), node("end", WorkflowNodeType.END)),
                List.of(edge("a", "start", "ok", "loop"), edge("b", "loop", "body", "body"),
                        edge("c", "body", "again", "loop"), edge("d", "loop", "done", "end")));
    }

    private void publish(Long appId, List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        WorkflowTemplate template = WorkflowPublishedReleaseFixtures.identity(WorkflowPublishedReleaseFixtures.template(nodes, edges),
                9000L + appId, appId, 101L, "flow", 1, WorkflowFlowMode.GRAPH, WorkflowTemplateStatus.PUBLISHED);
        templates.insert(WorkflowNativeRuntimeTestSupport.published(template));
    }

    private GraphWorkflowEngine engine(TestWorkflowPortSelector decisions) {
        WorkflowGraphCompiler compiler = new WorkflowGraphCompiler();
        return new GraphWorkflowEngine(templates,
                instances,
                runs,
                WorkflowNodeExecutorResolver.empty(),
                WorkflowApprovalCandidateResolver.staticSnapshot(),
                WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                ids::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                WorkflowRuntimeTransactions.direct(),
                WorkflowNativeRuntimeTestSupport.evaluator(templates, decisions));
    }

    private List<WorkflowToken> pending(WorkflowInstance instance) {
        return runs.findTokens(101L, instance.instanceId()).stream().filter(token -> token.status().equals("PENDING")).toList();
    }

    private WorkflowInstanceStatus state(WorkflowInstance instance) {
        return instances.findById(101L, instance.instanceId()).orElseThrow().status();
    }

    private WorkflowNodeRun succeeded(WorkflowNodeRun run) {
        return new WorkflowNodeRun(run.id(), run.tenantId(), run.workflowInstanceId(), run.nodeKey(), run.nodeType(),
                run.activationKey(), run.iterationNo(), run.iterationPath(), run.branchGroupKey(), run.joinEpoch(),
                WorkflowNodeRunStatus.SUCCEEDED, run.inputRefs(), run.inputRefs(), List.of("ok"), Map.of(), Map.of(),
                null, null, null, null, null, run.readyAt(), clock.instant(), clock.instant(), run.createdAt(), clock.instant(), run.versionNo() + 1);
    }

    private WorkflowNodeTemplate node(String key, WorkflowNodeType type) {
        return WorkflowPublishedReleaseFixtures.node(key, type, Map.of());
    }

    private WorkflowGraphEdge edge(String key, String from, String port, String to) {
        return new WorkflowGraphEdge(key, from, port, to, Map.of());
    }
}
