package io.saasforge.workflow.core.runtime;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotification;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutor;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphWorkflowEngineAttemptTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-08-25T10:00:00Z"), ZoneOffset.UTC);
    private InMemoryWorkflowTemplateRepository templateRepository;
    private InMemoryWorkflowInstanceRepository instanceRepository;
    private InMemoryWorkflowGraphRunRepository graphRepository;
    private GraphWorkflowEngine engine;

    @BeforeEach
    void setUp() {
        templateRepository = new InMemoryWorkflowTemplateRepository();
        instanceRepository = new InMemoryWorkflowInstanceRepository();
        graphRepository = new InMemoryWorkflowGraphRunRepository();
        AtomicLong idSequence = new AtomicLong(8000L);
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                idSequence::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
    }

    @Test
    void missingExecutorFailsVisiblyWithoutClaimingOrChangingTheReadyNode() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        assertThatThrownBy(() -> engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 10)))
                .isInstanceOf(WorkflowRuntimeException.class)
                .extracting(error -> ((WorkflowRuntimeException) error).errorCode())
                .isEqualTo("WORKFLOW_EXECUTOR_UNAVAILABLE");
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).isEmpty();
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).singleElement()
                .satisfies(run -> assertThat(run.nodeKey()).isEqualTo("fetch_data"));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE);
    }

    @Test
    void availableSiblingExecutesBeforeUnavailableExecutorIsReported() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "partial_executors", "partial_executors", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(node("start", WorkflowNodeType.START, 10), node("fork", WorkflowNodeType.FORK, 20),
                        node("left_missing", WorkflowNodeType.TOOL, 30), node("right", WorkflowNodeType.TOOL, 40),
                        node("join", WorkflowNodeType.JOIN, 50), node("end", WorkflowNodeType.END, 60)), Map.of(), new WorkflowGraphDefinition(List.of(edge("a", "start", "ok", "fork"),
                        edge("b", "fork", "left", "left_missing"), edge("c", "fork", "right", "right"),
                        edge("d", "left_missing", "ok", "join"), edge("e", "right", "ok", "join"),
                        edge("f", "join", "ok", "end")), Map.of(), Map.of()), Map.of(), null, null, clock.instant(), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                node -> node.nodeKey().equals("right") ? Optional.of(context ->
                        new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of())) : Optional.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "partial_executors", Map.of()));
        assertThatThrownBy(() -> engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 10)))
                .isInstanceOf(WorkflowRuntimeException.class)
                .extracting(error -> ((WorkflowRuntimeException) error).errorCode())
                .isEqualTo("WORKFLOW_EXECUTOR_UNAVAILABLE");
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).singleElement()
                .satisfies(run -> assertThat(run.nodeKey()).isEqualTo("left_missing"));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("right"))
                .singleElement().satisfies(run -> assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED));
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(attempt -> assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED));
    }

    @Test
    void unsupportedSubWorkflowReportsUnavailableWhileFormRemainsAUserWait() {
        for (WorkflowNodeType type : List.of(WorkflowNodeType.SUB_WORKFLOW, WorkflowNodeType.FORM)) {
            String code = "unsupported_" + type;
            templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, code, code, WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(node("start", WorkflowNodeType.START, 10), node("target", type == WorkflowNodeType.SUB_WORKFLOW ? WorkflowNodeType.TOOL : type, 20), node("end", WorkflowNodeType.END, 30)), Map.of(), new WorkflowGraphDefinition(List.of(edge("a", "start", "ok", "target"), edge("b", "target", "ok", "end")),
                            Map.of(), Map.of()), Map.of(), null, null, clock.instant(), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
            WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, code, Map.of()));
            if (type == WorkflowNodeType.SUB_WORKFLOW) {
                // New releases reject SUB_WORKFLOW; a legacy persisted READY run still needs a visible stop.
                WorkflowNodeRun run = graphRepository.findReadyNodeRuns(2L, instance.instanceId()).getFirst();
                graphRepository.updateNodeRun(new WorkflowNodeRun(run.id(), run.tenantId(), run.workflowInstanceId(),
                        run.nodeKey(), type, run.activationKey(), run.iterationNo(), run.iterationPath(), run.branchGroupKey(),
                        run.joinEpoch(), run.status(), run.inputRefs(), run.outputRefs(), run.selectedPorts(), run.error(),
                        run.draftPayload(), run.draftClientRevision(), run.draftSavedByType(), run.draftSavedById(),
                        run.draftSavedAt(), run.deadlineAt(), run.readyAt(), run.startedAt(), run.completedAt(),
                        run.createdAt(), run.updatedAt(), run.versionNo()));
            }
            var command = new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 10);
            if (type == WorkflowNodeType.FORM) {
                assertThat(engine.executeReadyNodes(command)).isZero();
            } else {
                assertThatThrownBy(() -> engine.executeReadyNodes(command)).isInstanceOf(WorkflowRuntimeException.class)
                        .extracting(error -> ((WorkflowRuntimeException) error).errorCode())
                        .isEqualTo("WORKFLOW_EXECUTOR_UNAVAILABLE");
            }
            assertThat(graphRepository.findAttempts(2L, instance.instanceId())).isEmpty();
        }
    }

    @Test
    void handledFailureCanJoinAnotherSuccessfulBranch() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "error_join", "error_join", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(node("start", WorkflowNodeType.START, 10), node("fork", WorkflowNodeType.FORK, 20),
                        node("left", WorkflowNodeType.TOOL, 30), node("right", WorkflowNodeType.TOOL, 40),
                        node("join", WorkflowNodeType.JOIN, 50), node("end", WorkflowNodeType.END, 60)), Map.of(), new WorkflowGraphDefinition(List.of(edge("a", "start", "ok", "fork"),
                        edge("b", "fork", "left", "left"), edge("c", "fork", "right", "right"),
                        edge("d", "left", "error", "join"), edge("e", "right", "ok", "join"),
                        edge("f", "join", "ok", "end")), Map.of(), Map.of()), Map.of(), null, null, clock.instant(), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "error_join", Map.of()));
        WorkflowNodeAttempt left = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "left");
        WorkflowNodeAttempt right = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "right");
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), left.id(),
                new WorkflowNodeExecutionResult.TerminalFailure("FAILED", "Tool failed")));
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), right.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of())));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.COMPLETED);
        assertThat(graphRepository.findJoinArrivals(2L, instance.instanceId(), "join:root")).hasSize(2);
    }

    @Test
    void cancellationRejectsASecondAppWithoutChangingRuntime() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        assertThatThrownBy(() -> engine.cancel(9L, 2L, instance.instanceId(), "SYS_USER", "1001"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("source app mismatch");
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE);
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).hasSize(1);
    }

    @Test
    void dueWaitClosesSubscriptionAndAttemptWithoutAnotherSignal() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        Instant deadline = clock.instant().plusSeconds(1);
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.WaitingSignal("external.done", "wait-1", Map.of(), deadline)));
        assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow().deadlineAt()).isEqualTo(deadline);
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                Clock.offset(clock, java.time.Duration.ofSeconds(2)),
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        assertThat(engine.expireDueWaits(2L, instance.instanceId(), 10)).isEqualTo(1);
        assertThat(engine.expireDueWaits(2L, instance.instanceId(), 10)).isZero();
        assertThat(graphRepository.findSignalSubscriptions(2L, instance.instanceId())).singleElement()
                .satisfies(subscription -> assertThat(subscription.status()).isEqualTo("TIMED_OUT"));
        assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow().status())
                .isEqualTo(WorkflowNodeRunStatus.FAILED);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(value -> assertThat(value.status()).isEqualTo(WorkflowNodeAttemptStatus.TERMINAL_FAILED));
    }

    @Test
    void schedulerRecoversExpiredExternalExecutionWithoutReplayingIt() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        MutableClock runtimeClock = new MutableClock(clock.instant());
        java.util.concurrent.atomic.AtomicInteger executions = new java.util.concurrent.atomic.AtomicInteger();
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                node -> Optional.of(context -> {
                    executions.incrementAndGet();
                    runtimeClock.setInstant(clock.instant().plusSeconds(301));
                    assertThat(engine.recoverExpiredAttempts(2L, instance.instanceId(), 10)).isEqualTo(1);
                    return new WorkflowNodeExecutionResult.Succeeded(Map.of("late", true), List.of("ok"), Map.of());
                }),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                runtimeClock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 10))).isEqualTo(1);
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 10))).isZero();
        assertThat(executions.get()).isEqualTo(1);
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .anyMatch(event -> event.eventType().equals("NODE_ATTEMPT_LATE"));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .anyMatch(run -> run.status() == WorkflowNodeRunStatus.RECONCILIATION_REQUIRED && run.outputRefs().isEmpty());
    }

    @Test
    void executorRunsBetweenCommittedTransactionsAndAmbientTransactionsAreRejected() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        TestTransactionManager manager = new TestTransactionManager();
        var transactions = new io.saasforge.workflow.adapter.transaction.SpringWorkflowRuntimeTransactions(manager);
        WorkflowNodeExecutorResolver resolver = node -> Optional.of(context -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(manager.commits).isPositive();
            assertThat(graphRepository.findAttempts(2L, instance.instanceId())).anyMatch(attempt ->
                    attempt.status() == WorkflowNodeAttemptStatus.RUNNING && attempt.leaseUntil() != null);
            return new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of());
        });
        var compiler = new WorkflowGraphCompiler();
        var hasher = new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher();
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                resolver,
                WorkflowApprovalCandidateResolver.staticSnapshot(),
                WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9000)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository,
                new io.saasforge.workflow.adapter.json.JacksonWorkflowCompiledPayloadCodec(
                        new tools.jackson.databind.json.JsonMapper(), hasher),
                hasher),
                transactions,
                WorkflowNativeConditionEvaluator.unavailable());
        new org.springframework.transaction.support.TransactionTemplate(manager).execute(status -> {
            assertThatThrownBy(() -> engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 1)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("transaction-free");
            return null;
        });
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 1))).isEqualTo(1);
        assertThat(manager.commits).isGreaterThanOrEqualTo(3);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(attempt -> assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED));
    }

    private static final class TestTransactionManager
            extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        private int commits;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected boolean isExistingTransaction(Object transaction) {
            return org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive();
        }
        @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
        @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
    }

    @Test
    void handledFailureReachesItsErrorExit() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "error_flow", "error_flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(node("start", WorkflowNodeType.START, 10), node("tool", WorkflowNodeType.TOOL, 20),
                        node("recovery", WorkflowNodeType.FORM, 30), node("end", WorkflowNodeType.END, 40)), Map.of(), new WorkflowGraphDefinition(List.of(edge("a", "start", "ok", "tool"),
                        edge("b", "tool", "error", "recovery"), edge("c", "recovery", "ok", "end")), Map.of(), Map.of()), Map.of(), null, null, clock.instant(), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "error_flow", Map.of()));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "tool");
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.TerminalFailure("FAILED", "Tool failed")));
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("recovery");
    }

    @Test
    void waitingSignalWithoutExecutionLeaseIsNotReconciledAfterFiveMinutes() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.WaitingSignal("external.done", "wait-later", Map.of(), clock.instant().plusSeconds(3600))));
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                Clock.offset(clock, java.time.Duration.ofSeconds(400)),
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("onTime", true), List.of("ok"), Map.of())));
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(value -> assertThat(value.status()).isEqualTo(WorkflowNodeAttemptStatus.WAITING_SIGNAL));
    }

    @Test
    void waitingApprovalWithoutExecutionLeaseIsNotReconciledAfterFiveMinutes() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.WaitingApproval(Map.of("mode", "FIRST_DECISION"), Map.of("userIds", List.of("1001")), Map.of(), clock.instant().plusSeconds(3600))));
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                Clock.offset(clock, java.time.Duration.ofSeconds(400)),
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("approved", true), List.of("ok"), Map.of())));
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(value -> assertThat(value.status()).isEqualTo(WorkflowNodeAttemptStatus.WAITING_APPROVAL));
    }

    @Test
    void expiredAttemptRequiresReconciliationAndCannotPublishOutput() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        WorkflowNodeAttempt expired = new WorkflowNodeAttempt(attempt.id(),
                attempt.tenantId(),
                attempt.workflowInstanceId(),
                attempt.nodeRunId(),
                attempt.attemptNo(),
                WorkflowNodeAttemptStatus.RUNNING,
                attempt.executorType(),
                attempt.executorRef(),
                attempt.inputDigest(),
                attempt.idempotencyKey(),
                null,
                null,
                1L,
                clock.instant().minusSeconds(1),
                clock.instant().minusSeconds(301),
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                attempt.createdAt(),
                clock.instant(),
                attempt.versionNo() + 1);
        graphRepository.updateAttempt(expired);
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("late", true), List.of("ok"), Map.of())));
        assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow().status())
                .isEqualTo(WorkflowNodeRunStatus.RECONCILIATION_REQUIRED);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement()
                .satisfies(value -> assertThat(value.status()).isEqualTo(WorkflowNodeAttemptStatus.UNKNOWN));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("normalize_data");
    }

    @Test
    void cancellingApprovalClosesTaskAttemptNodeAndNotification() {
        RecordingApprovalTaskNotifier notifier = new RecordingApprovalTaskNotifier();
        engine = approvalEngine(WorkflowApprovalCandidateResolver.staticSnapshot(), notifier);
        WorkflowInstance instance = startGraphAtReadyApprovalNode();
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        engine.cancel(1L, 2L, instance.instanceId(), "SYS_USER", "1001");
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId()))
                .allMatch(task -> task.status() == WorkflowApprovalTaskStatus.CANCELLED);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .allMatch(attempt -> attempt.status() == WorkflowNodeAttemptStatus.CANCELLED);
        assertThat(notifier.cancelled).hasSize(1);
    }

    @Test
    void oldAttemptCannotReplaceTheLatestAttempt() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt old = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        WorkflowNodeAttempt latest = new WorkflowNodeAttempt(99999L,
                old.tenantId(),
                old.workflowInstanceId(),
                old.nodeRunId(),
                old.attemptNo() + 1,
                WorkflowNodeAttemptStatus.RUNNING,
                old.executorType(),
                old.executorRef(),
                old.inputDigest(),
                "new-attempt",
                null,
                null,
                1L,
                (clock.instant()).plusSeconds(300),
                clock.instant(),
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                clock.instant(),
                clock.instant(),
                0);
        graphRepository.insertAttempt(latest);
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), old.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of("stale", true), List.of("ok"), Map.of())));
        assertThat(graphRepository.findNodeRunForUpdate(2L, old.nodeRunId()).orElseThrow().outputRefs()).isEmpty();
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .anyMatch(event -> event.eventType().equals("NODE_ATTEMPT_LATE"));
    }

    @Test
    void executesReadyToolNodeThroughRegisteredExecutorAndAdvancesGraph() {
        List<WorkflowNodeExecutionContext> contexts = new ArrayList<>();
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        WorkflowNodeExecutor executor = context -> {
            contexts.add(context);
            return new WorkflowNodeExecutionResult.Succeeded(
                    Map.of("artifactRef", "file:tool-output", "nested", nested),
                    List.of("ok"),
                    Map.of("tokens", 128)
            );
        };
        WorkflowNodeExecutorResolver resolver = node -> node.nodeType() == WorkflowNodeType.TOOL
                ? Optional.of(executor)
                : Optional.empty();
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                resolver,
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "tool_flow", "tool_flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node(
                                "fetch_data",
                                WorkflowNodeType.TOOL,
                                20,
                                Map.of("executorRef", "tool:fetch-data:v1")
                        ),
                        node("end", WorkflowNodeType.END, 30)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_fetch", "start", "ok", "fetch_data"),
                                edge("fetch_to_end", "fetch_data", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(
                1L,
                2L,
                "tool_flow",
                Map.of("sourceRef", "input:1001", "nested", nested)
        ));

        int executed = engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));

        assertThat(executed).isEqualTo(1);
        assertThat(contexts)
                .singleElement()
                .satisfies(context -> {
                    assertThat(context.tenantId()).isEqualTo(2L);
                    assertThat(context.workflowInstanceId()).isEqualTo(instance.instanceId());
                    assertThat(context.nodeKey()).isEqualTo("fetch_data");
                    assertThat(context.nodeType()).isEqualTo(WorkflowNodeType.TOOL);
                    assertThat(context.inputRefs()).containsEntry("sourceRef", "input:1001");
                    assertThat(context.inputRefs().get("nested")).isEqualTo(nested);
                    assertThat(context.nodeConfig()).containsEntry("executorRef", "tool:fetch-data:v1");
                    assertThat(context.attemptNo()).isEqualTo(1);
                });
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("fetch_data"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs()).containsEntry("artifactRef", "file:tool-output");
                    assertThat(nodeRun.outputRefs().get("nested")).isEqualTo(nested);
                    assertThat(nodeRun.selectedPorts()).containsExactly("ok");
                });
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED);
                    assertThat(attempt.executorType()).isEqualTo("TOOL");
                    assertThat(attempt.executorRef()).isEqualTo("tool:fetch-data:v1");
                    assertThat(attempt.usage()).containsEntry("tokens", 128);
                    assertThat(attempt.result().get("nested")).isEqualTo(nested);
                });
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).filteredOn(token -> "end".equals(token.targetNodeKey()))
                .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("end"))
                .singleElement().satisfies(run -> assertThat(run.inputRefs().get("nested")).isEqualTo(nested));
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void missingExecutorLeavesNodeReadyForManualDispatchAfterConfigurationRepair() {
        WorkflowInstance instance = startGraphAtReadyToolNode();

        assertThatThrownBy(() -> engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5)))
                .isInstanceOf(WorkflowRuntimeException.class);

        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .containsExactly("fetch_data");
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).isEmpty();
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                node -> Optional.of(context ->
                        new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of())),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9500)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5))).isEqualTo(2);
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void approvalExecutorPutsApprovalNodeIntoWaitingState() {
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                new WorkflowApprovalNodeExecutorResolver(clock),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = startGraphAtReadyApprovalNode();

        int executed = engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));

        assertThat(executed).isEqualTo(1);
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("approval"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.WAITING_APPROVAL);
                    assertThat(nodeRun.outputRefs()).isEmpty();
                    assertThat(nodeRun.selectedPorts()).isEmpty();
                });
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.WAITING_APPROVAL);
                    assertThat(attempt.executorType()).isEqualTo("APPROVAL");
                    assertThat(attempt.result()).containsEntry("policy", Map.of("mode", "FIRST_DECISION"));
                    assertThat(attempt.result()).containsEntry(
                            "assigneePolicy",
                            Map.of("userIds", List.of("1001"))
                    );
                    assertThat(attempt.result()).containsEntry(
                            "decisionSchema",
                            Map.of("ports", List.of("approved", "rejected"))
                    );
                    assertThat(attempt.result())
                            .containsEntry("deadline", Instant.parse("2026-08-25T11:00:00Z").toString());
                });
    }

    @Test
    void approvalDecisionCompletesWaitingApprovalAndAdvancesSelectedPort() {
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                new WorkflowApprovalNodeExecutorResolver(clock),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = startGraphAtReadyApprovalNode();
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(nodeRun -> nodeRun.nodeKey().equals("approval"))
                .findFirst()
                .orElseThrow();

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of("decision", "APPROVE", "decidedByType", "SYS_USER", "decidedById", "1001"),
                List.of("approved")
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("approval"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs()).containsEntry("decision", "approved");
                    assertThat(nodeRun.selectedPorts()).containsExactly("approved");
                });
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED);
                    assertThat(attempt.result()).containsEntry("decision", "approved");
                });
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .extracting(WorkflowRunEvent::eventType)
                .contains("APPROVAL_DECIDED");
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void approvalAllWaitsForEveryConfiguredCandidateBeforeAdvancing() {
        engine = approvalEngine();
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "ALL_APPROVE"),
                Map.of("userIds", List.of("1001", "1002"))
        );
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1001"
                ),
                List.of("approved")
        ));

        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow().status())
                .isEqualTo(WorkflowNodeRunStatus.WAITING_APPROVAL);
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .doesNotContain("end");

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1002"
                ),
                List.of("approved")
        ));

        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow())
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs())
                            .containsEntry("approvalPolicyMode", "ALL_APPROVE")
                            .containsEntry("approvalDecisionCount", 2);
                });
        assertThat(instanceRepository.findById(2L, instance.instanceId()).orElseThrow().status())
                .isEqualTo(io.saasforge.workflow.core.WorkflowInstanceStatus.COMPLETED);
    }

    @Test
    void emptyResolvedApprovalCandidatesPersistAnActionableFailure() {
        engine = approvalEngine(query -> new WorkflowApprovalCandidateSet(List.of()));
        WorkflowInstance instance = startGraphAtReadyApprovalNode();
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        assertThat(approvalRun(instance).status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId())).isEmpty();
        assertThat(engine.terminalFailureCode(1L, 2L, instance.instanceId()))
                .contains("WORKFLOW_APPROVAL_CANDIDATES_INVALID");
        assertThat(engine.nextExecutionAt(1L, 2L, instance.instanceId())).isEmpty();
    }

    @Test
    void allApproveUsesTheFrozenResolvedCandidateCount() {
        engine = approvalEngine(query -> new WorkflowApprovalCandidateSet(List.of("SYS_USER:1001", "SYS_USER:1002")));
        WorkflowInstance instance = startGraphAtReadyApprovalNode(Map.of("mode", "ALL_APPROVE"),
                Map.of("userIds", List.of("1001", "1002", "1003")));
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId())).singleElement()
                .satisfies(task -> assertThat(task.requiredApprovals()).isEqualTo(2));
        for (String actor : List.of("1001", "1002")) {
            engine.decideApproval(new DecideWorkflowApprovalCommand(2L, instance.instanceId(), approvalRun(instance).id(),
                    Map.of("decidedByType", "SYS_USER", "decidedById", actor), List.of("approved")));
        }
        assertThat(approvalRun(instance).outputRefs()).containsEntry("decision", "approved");
    }

    @Test
    void approvalNOfCompletesAfterRequiredApprovalCount() {
        engine = approvalEngine();
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "APPROVE_QUORUM", "requiredApprovals", 2),
                Map.of("userIds", List.of("1001", "1002", "1003"))
        );
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1001"
                ),
                List.of("approved")
        ));
        assertThatThrownBy(() -> engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1001"
                ),
                List.of("approved")
        ))).isInstanceOf(IllegalStateException.class).hasMessageContaining("already decided");

        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow().status())
                .isEqualTo(WorkflowNodeRunStatus.WAITING_APPROVAL);

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1002"
                ),
                List.of("approved")
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("approval"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.outputRefs())
                            .containsEntry("approvalPolicyMode", "APPROVE_QUORUM")
                            .containsEntry("approvalRequiredApprovals", 2)
                            .containsEntry("approvalDecisionCount", 2);
                });
    }

    @Test
    void approvalAllowsActorInFrozenResolvedCandidateSet() {
        engine = approvalEngine(query -> new WorkflowApprovalCandidateSet(List.of("SYS_USER:1001")));
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("1001"))
        );
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);

        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1001"
                ),
                List.of("approved"),
                List.of("SYS_USER:1001", "ROLE:COMPLIANCE_REVIEWER")
        ));

        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow().status())
                .isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId()))
                .singleElement()
                .satisfies(task -> assertThat(task.candidateKeys()).containsExactly("SYS_USER:1001"));
        assertThat(graphRepository.findApprovalDecisions(
                2L,
                graphRepository.findApprovalTasks(2L, instance.instanceId()).getFirst().id()
        ))
                .singleElement()
                .satisfies(decision -> {
                    assertThat(decision.deciderType()).isEqualTo("SYS_USER");
                    assertThat(decision.deciderId()).isEqualTo("1001");
                });
    }

    @Test
    void approvalRejectsActorWithoutMatchingResolvedCandidate() {
        engine = approvalEngine(query -> new WorkflowApprovalCandidateSet(List.of("SYS_USER:1001")));
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("1001"))
        );
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);

        assertThatThrownBy(() -> engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1002"
                ),
                List.of("approved"),
                List.of("SYS_USER:1002")
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APPROVAL decider is not a configured candidate");
    }

    @Test
    void approvalNotifierIsCalledWhenTaskCreatedAndCompleted() {
        RecordingApprovalTaskNotifier notifier = new RecordingApprovalTaskNotifier();
        engine = approvalEngine(
                query -> new WorkflowApprovalCandidateSet(query.snapshotCandidateKeys()),
                notifier
        );
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("1001"))
        );

        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);
        engine.decideApproval(new DecideWorkflowApprovalCommand(
                2L,
                instance.instanceId(),
                approvalRun.id(),
                Map.of(
                        "decision", "APPROVE",
                        "decidedByType", "SYS_USER",
                        "decidedById", "1001"
                ),
                List.of("approved"),
                List.of("SYS_USER:1001")
        ));

        assertThat(notifier.created)
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.sourceAppId()).isEqualTo(1L);
                    assertThat(notification.tenantId()).isEqualTo(2L);
                    assertThat(notification.workflowInstanceId()).isEqualTo(instance.instanceId());
                    assertThat(notification.flowCode()).isEqualTo("approval_flow");
                    assertThat(notification.flowVersion()).isEqualTo(1);
                    assertThat(notification.nodeRunId()).isEqualTo(approvalRun.id());
                    assertThat(notification.nodeKey()).isEqualTo("approval");
                    assertThat(notification.nodeName()).isEqualTo("approval");
                    assertThat(notification.status()).isEqualTo(WorkflowApprovalTaskStatus.ACTIVE);
                    assertThat(notification.candidateKeys()).containsExactly("SYS_USER:1001");
                    assertThat(notification.deadlineAt()).isEqualTo(Instant.parse("2026-08-25T11:00:00Z"));
                });
        assertThat(notifier.completed)
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.workflowInstanceId()).isEqualTo(instance.instanceId());
                    assertThat(notification.nodeRunId()).isEqualTo(approvalRun.id());
                    assertThat(notification.status()).isEqualTo(WorkflowApprovalTaskStatus.COMPLETED);
                    assertThat(notification.candidateKeys()).containsExactly("SYS_USER:1001");
                });
    }

    @Test
    void approvalTimeoutUsesConfiguredTimeoutPort() {
        MutableClock mutableClock = new MutableClock(Instant.parse("2026-08-25T10:00:00Z"));
        engine = approvalEngine(mutableClock);
        WorkflowInstance instance = startGraphAtReadyApprovalNodeWithTimeoutPort();
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);
        mutableClock.setInstant(Instant.parse("2026-08-25T11:00:01Z"));

        int expired = engine.expireDueApprovals(new ExpireDueWorkflowApprovalsCommand(
                2L,
                instance.instanceId(),
                5
        ));

        assertThat(expired).isEqualTo(1);
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId()))
                .singleElement()
                .satisfies(task -> assertThat(task.status()).isEqualTo(WorkflowApprovalTaskStatus.TIMED_OUT));
        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow())
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.selectedPorts()).containsExactly("timeout");
                    assertThat(nodeRun.outputRefs()).containsEntry("approvalTaskStatus", "TIMED_OUT");
                });
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.TIMED_OUT);
                    assertThat(attempt.result()).containsEntry("approvalTaskStatus", "TIMED_OUT");
                });
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .extracting(WorkflowNodeRun::nodeKey)
                .contains("timeout_handler");
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .extracting(WorkflowRunEvent::eventType)
                .contains("APPROVAL_TIMED_OUT");
    }

    @Test
    void approvalTimeoutWithoutTimeoutPortFailsNode() {
        MutableClock mutableClock = new MutableClock(Instant.parse("2026-08-25T10:00:00Z"));
        engine = approvalEngine(mutableClock);
        WorkflowInstance instance = startGraphAtReadyApprovalNode(
                Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("1001"))
        );
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun approvalRun = approvalRun(instance);
        mutableClock.setInstant(Instant.parse("2026-08-25T11:00:01Z"));

        int expired = engine.expireDueApprovals(new ExpireDueWorkflowApprovalsCommand(
                2L,
                instance.instanceId(),
                5
        ));

        assertThat(expired).isEqualTo(1);
        assertThat(graphRepository.findApprovalTasks(2L, instance.instanceId()))
                .singleElement()
                .satisfies(task -> assertThat(task.status()).isEqualTo(WorkflowApprovalTaskStatus.TIMED_OUT));
        assertThat(graphRepository.findNodeRunForUpdate(2L, approvalRun.id()).orElseThrow())
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
                    assertThat(nodeRun.selectedPorts()).isEmpty();
                    assertThat(nodeRun.error()).containsEntry("errorCode", "APPROVAL_TIMEOUT");
                });
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .singleElement()
                .satisfies(attempt -> {
                    assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.TIMED_OUT);
                    assertThat(attempt.error()).containsEntry("errorCode", "APPROVAL_TIMEOUT");
                });
    }

    @Test
    void acceptingSuccessResultActivatesDownstreamNodeOnce() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");

        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(
                        Map.of("dataset", "file:1001"),
                        List.of("ok"),
                        Map.of("cost", "0.01")
                )
        ));
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(
                        Map.of("dataset", "file:1001"),
                        List.of("ok"),
                        Map.of("cost", "0.01")
                )
        ));

        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(node -> node.nodeKey().equals("normalize_data"))
                .hasSize(1);
    }

    @Test
    void rejectsExecutorSelectedPortThatIsNotPublished() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");

        assertThatThrownBy(() -> engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("dynamic_node_key"), Map.of())
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("selected port is not published");
    }

    @Test
    void reschedulesDueRetryNodeAndUsesNextAttemptNumber() {
        MutableClock mutableClock = new MutableClock(Instant.parse("2026-08-25T10:00:00Z"));
        List<Integer> attemptNumbers = new ArrayList<>();
        WorkflowNodeExecutor executor = context -> {
            attemptNumbers.add(context.attemptNo());
            if (context.attemptNo() == 1) {
                return new WorkflowNodeExecutionResult.RetryableFailure(
                        "RATE_LIMIT",
                        "TRANSIENT",
                        mutableClock.instant().plusSeconds(60)
                );
            }
            return new WorkflowNodeExecutionResult.Succeeded(
                    Map.of("artifactRef", "file:retry-output"),
                    List.of("ok"),
                    Map.of("tokens", 64)
            );
        };
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                node -> node.nodeType() == WorkflowNodeType.TOOL ? Optional.of(executor) : Optional.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                mutableClock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = startGraphAtReadyToolNode();

        int firstExecuted = engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        int earlyRescheduled = engine.rescheduleDueRetries(new RescheduleDueGraphRetriesCommand(2L, instance.instanceId(), 5));
        mutableClock.setInstant(Instant.parse("2026-08-25T10:01:01Z"));
        int dueRescheduled = engine.rescheduleDueRetries(new RescheduleDueGraphRetriesCommand(2L, instance.instanceId(), 5));
        int secondExecuted = engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 1));

        assertThat(firstExecuted).isEqualTo(1);
        assertThat(earlyRescheduled).isZero();
        assertThat(dueRescheduled).isEqualTo(1);
        assertThat(secondExecuted).isEqualTo(1);
        assertThat(attemptNumbers).containsExactly(1, 2);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .extracting(WorkflowNodeAttempt::attemptNo)
                .containsExactly(1, 2);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId()))
                .extracting(WorkflowNodeAttempt::status)
                .containsExactly(
                        WorkflowNodeAttemptStatus.RETRYABLE_FAILED,
                        WorkflowNodeAttemptStatus.SUCCEEDED
                );
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .filteredOn(nodeRun -> nodeRun.nodeKey().equals("fetch_data"))
                .singleElement()
                .satisfies(nodeRun -> {
                    assertThat(nodeRun.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(nodeRun.error()).isEmpty();
                    assertThat(nodeRun.outputRefs()).containsEntry("artifactRef", "file:retry-output");
                });
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .extracting(WorkflowRunEvent::eventType)
                .contains("NODE_RETRY_READY");
    }

    @Test
    void legacyAcceptedSuccessPreservesNestedRefsAndReplayIsIdempotent() {
        WorkflowInstance instance = startGraphAtReadyToolNode();
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "fetch_data");
        WorkflowNodeRun before = graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow();
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("note", new Object());
        assertThatThrownBy(() -> engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(invalid, List.of("ok"), Map.of())))).isInstanceOf(IllegalArgumentException.class);
        assertThat(graphRepository.findAttemptForUpdate(2L, attempt.id()).orElseThrow()).isSameAs(attempt);
        assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow()).isSameAs(before);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("nested", nested);
        AcceptWorkflowAttemptResultCommand command = new AcceptWorkflowAttemptResultCommand(2L, instance.instanceId(), attempt.id(),
                new WorkflowNodeExecutionResult.Succeeded(raw, List.of("ok"), Map.of()));
        engine.acceptAttemptResult(command);
        raw.put("late", true);
        WorkflowNodeAttempt saved = graphRepository.findAttemptForUpdate(2L, attempt.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED);
        assertThat(saved.result()).containsOnlyKeys("nested");
        assertThat(saved.result().get("nested")).isEqualTo(nested);
        assertThat(graphRepository.findNodeRunForUpdate(2L, attempt.nodeRunId()).orElseThrow().outputRefs().get("nested")).isEqualTo(nested);
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).filteredOn(token -> "normalize_data".equals(token.targetNodeKey()))
                .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).singleElement().satisfies(run -> {
            assertThat(run.nodeKey()).isEqualTo("normalize_data");
            assertThat(run.inputRefs().get("nested")).isEqualTo(nested);
            assertThat(run.inputRefs()).doesNotContainKey("late");
        });
        int eventCount = graphRepository.findEvents(2L, instance.instanceId()).size();
        int tokenCount = graphRepository.findTokens(2L, instance.instanceId()).size();
        engine.acceptAttemptResult(command);
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).hasSize(1);
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).hasSize(tokenCount);
        assertThat(graphRepository.findEvents(2L, instance.instanceId())).hasSize(eventCount);
    }

    @Test
    void legacyExecutorInvalidSuccessBecomesExecutorException() {
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("note", new Object());
        WorkflowNodeExecutor executor = context -> new WorkflowNodeExecutionResult.Succeeded(invalid, List.of("ok"), Map.of());
        engine = new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                node -> Optional.of(executor),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        WorkflowInstance instance = startGraphAtReadyToolNode();
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5))).isEqualTo(1);
        assertThat(graphRepository.findAttempts(2L, instance.instanceId())).singleElement().satisfies(attempt -> {
            assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.TERMINAL_FAILED);
            assertThat(attempt.error()).containsEntry("errorCode", "EXECUTOR_EXCEPTION");
        });
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("fetch_data"))
                .singleElement().satisfies(run -> {
                    assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.FAILED);
                    assertThat(run.error()).containsEntry("errorCode", "EXECUTOR_EXCEPTION");
                });
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).noneMatch(token -> "normalize_data".equals(token.targetNodeKey()));
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).extracting(WorkflowNodeRun::nodeKey).doesNotContain("normalize_data");
    }

    @Test
    void legacyApprovalMergePreservesNestedRefsAndEngineMetadata() {
        engine = approvalEngine();
        WorkflowInstance instance = startGraphAtReadyApprovalNode();
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(2L, instance.instanceId(), 5));
        WorkflowNodeRun before = approvalRun(instance);
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("note", new Object());
        assertThatThrownBy(() -> engine.decideApproval(new DecideWorkflowApprovalCommand(2L, instance.instanceId(), before.id(), invalid, List.of("approved"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(approvalRun(instance)).isSameAs(before);
        Long taskId = graphRepository.findApprovalTaskForUpdate(2L, before.id()).orElseThrow().id();
        assertThat(graphRepository.findApprovalDecisions(2L, taskId)).isEmpty();
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        engine.decideApproval(new DecideWorkflowApprovalCommand(2L, instance.instanceId(), before.id(),
                Map.of("nested", nested, "decidedByType", "SYS_USER", "decidedById", "1001", "approvalTaskId", "wrong", "approvalPolicyMode", "wrong",
                        "approvalRequiredApprovals", -1, "approvalCandidateCount", -1, "approvalDecisionCount", -1), List.of("approved")));
        WorkflowNodeAttempt attempt = graphRepository.findAttempts(2L, instance.instanceId()).getFirst();
        WorkflowToken token = graphRepository.findTokens(2L, instance.instanceId()).stream()
                .filter(value -> "end".equals(value.targetNodeKey())).findFirst().orElseThrow();
        for (Map<String, Object> refs : List.of(attempt.result(), approvalRun(instance).outputRefs(), token.payloadRefs())) {
            assertThat(refs.get("nested")).isEqualTo(nested);
            assertThat(refs).containsEntry("approvalTaskId", taskId.toString()).containsEntry("approvalPolicyMode", "FIRST_DECISION")
                    .containsEntry("approvalRequiredApprovals", 1).containsEntry("approvalCandidateCount", 1).containsEntry("approvalDecisionCount", 1);
        }
        assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED);
        assertThat(approvalRun(instance).status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
        assertThat(graphRepository.findEvents(2L, instance.instanceId())).extracting(WorkflowRunEvent::eventType).contains("APPROVAL_DECIDED");
    }

    private WorkflowInstance startGraphAtReadyToolNode() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "data_pipeline", "data_pipeline", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("fetch_data", WorkflowNodeType.TOOL, 20),
                        node("normalize_data", WorkflowNodeType.TOOL, 30),
                        node("end", WorkflowNodeType.END, 40)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_fetch", "start", "ok", "fetch_data"),
                                edge("fetch_to_normalize", "fetch_data", "ok", "normalize_data"),
                                edge("normalize_to_end", "normalize_data", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        return engine.start(new StartGraphWorkflowCommand(1L, 2L, "data_pipeline", Map.of()));
    }

    private GraphWorkflowEngine approvalEngine() {
        return approvalEngine(WorkflowApprovalCandidateResolver.staticSnapshot());
    }

    private GraphWorkflowEngine approvalEngine(Clock runtimeClock) {
        return approvalEngine(runtimeClock, WorkflowApprovalCandidateResolver.staticSnapshot(), WorkflowApprovalTaskNotifier.noop());
    }

    private GraphWorkflowEngine approvalEngine(WorkflowApprovalCandidateResolver candidateResolver) {
        return approvalEngine(candidateResolver, WorkflowApprovalTaskNotifier.noop());
    }

    private GraphWorkflowEngine approvalEngine(
            WorkflowApprovalCandidateResolver candidateResolver,
            WorkflowApprovalTaskNotifier approvalTaskNotifier
    ) {
        return approvalEngine(clock, candidateResolver, approvalTaskNotifier);
    }

    private GraphWorkflowEngine approvalEngine(
            Clock runtimeClock,
            WorkflowApprovalCandidateResolver candidateResolver,
            WorkflowApprovalTaskNotifier approvalTaskNotifier
    ) {
        return new GraphWorkflowEngine(templateRepository,
                instanceRepository,
                graphRepository,
                new WorkflowApprovalNodeExecutorResolver(runtimeClock),
                candidateResolver,
                approvalTaskNotifier,
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000L)::incrementAndGet,
                runtimeClock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
    }

    private WorkflowNodeRun approvalRun(WorkflowInstance instance) {
        return graphRepository.findNodeRuns(2L, instance.instanceId()).stream()
                .filter(nodeRun -> nodeRun.nodeKey().equals("approval"))
                .findFirst()
                .orElseThrow();
    }

    private WorkflowInstance startGraphAtReadyApprovalNode() {
        return startGraphAtReadyApprovalNode(
                Map.of("mode", "FIRST_DECISION"),
                Map.of("userIds", List.of("1001"))
        );
    }

    private WorkflowInstance startGraphAtReadyApprovalNode(
            Map<String, Object> policy,
            Map<String, Object> assigneePolicy
    ) {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "approval_flow", "approval_flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node(
                                "approval",
                                WorkflowNodeType.APPROVAL,
                                20,
                                Map.of(
                                        "policy", policy,
                                        "assigneePolicy", assigneePolicy,
                                        "deadline", Map.of("mode", "RELATIVE", "seconds", 3600)
                                )
                        ),
                        node("end", WorkflowNodeType.END, 30),
                        node("rejected_end", WorkflowNodeType.END, 40)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_approval", "start", "ok", "approval"),
                                edge("approval_to_rejected", "approval", "rejected", "rejected_end"),
                                edge("approval_to_end", "approval", "approved", "end")
                        ),
                        Map.of(),
                        Map.of()
                ), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        return engine.start(new StartGraphWorkflowCommand(1L, 2L, "approval_flow", Map.of()));
    }

    private WorkflowInstance startGraphAtReadyApprovalNodeWithTimeoutPort() {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "approval_timeout_flow", "approval_timeout_flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node(
                                "approval",
                                WorkflowNodeType.APPROVAL,
                                20,
                                Map.of(
                                        "policy", Map.of("mode", "FIRST_DECISION"),
                                        "assigneePolicy", Map.of("userIds", List.of("1001")),
                                        "timeoutPort", "timeout",
                                        "deadline", Map.of("mode", "RELATIVE", "seconds", 3600)
                                )
                        ),
                        node("timeout_handler", WorkflowNodeType.TOOL, 30),
                        node("end", WorkflowNodeType.END, 40),
                        node("rejected_end", WorkflowNodeType.END, 50)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_approval", "start", "ok", "approval"),
                                edge("approval_to_rejected", "approval", "rejected", "rejected_end"),
                                edge("approval_to_end", "approval", "approved", "end"),
                                edge("approval_to_timeout_handler", "approval", "timeout", "timeout_handler")
                        ),
                        Map.of(),
                        Map.of()
                ), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:GraphWorkflowEngineAttemptTest"), java.time.Instant.EPOCH))));
        return engine.start(new StartGraphWorkflowCommand(1L, 2L, "approval_timeout_flow", Map.of()));
    }

    private WorkflowNodeTemplate node(String nodeKey, WorkflowNodeType nodeType, int sortNo) {
        return node(nodeKey, nodeType, sortNo, Map.of());
    }

    private WorkflowNodeTemplate node(
            String nodeKey,
            WorkflowNodeType nodeType,
            int sortNo,
            Map<String, Object> config
    ) {
        return new WorkflowNodeTemplate(
                nodeKey,
                nodeKey,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                nodeKey,
                sortNo,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of()
        );
    }

    private WorkflowGraphEdge edge(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey) {
        return new WorkflowGraphEdge(edgeKey, sourceNodeKey, sourcePort, targetNodeKey, Map.of());
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> instant;

        private MutableClock(Instant instant) {
            this.instant = new AtomicReference<>(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant.get();
        }

        private void setInstant(Instant instant) {
            this.instant.set(instant);
        }
    }

    private static final class RecordingApprovalTaskNotifier implements WorkflowApprovalTaskNotifier {

        private final List<WorkflowApprovalTaskNotification> created = new ArrayList<>();
        private final List<WorkflowApprovalTaskNotification> completed = new ArrayList<>();
        private final List<WorkflowApprovalTaskNotification> cancelled = new ArrayList<>();

        @Override
        public void onApprovalTaskCreated(WorkflowApprovalTaskNotification notification) {
            created.add(notification);
        }

        @Override
        public void onApprovalTaskCompleted(WorkflowApprovalTaskNotification notification) {
            completed.add(notification);
        }

        @Override
        public void onApprovalTaskCancelled(WorkflowApprovalTaskNotification notification) {
            cancelled.add(notification);
        }

        @Override
        public void onApprovalTaskTimedOut(WorkflowApprovalTaskNotification notification) {
        }
    }
}
