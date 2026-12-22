package io.saasforge.workflow.core.runtime;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowSignalServiceTest {

    private final Instant now = Instant.parse("2026-08-25T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private InMemoryWorkflowTemplateRepository templateRepository;
    private InMemoryWorkflowInstanceRepository instanceRepository;
    private InMemoryWorkflowGraphRunRepository graphRepository;
    private GraphWorkflowEngine engine;
    private WorkflowSignalService signalService;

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
        signalService = new WorkflowSignalService(instanceRepository, graphRepository, engine, clock, io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct());
    }

    @Test
    void concurrentCancellationAndSignalFinishWithoutDeadlockOrRevival() throws Exception {
        WorkflowInstance instance = startGraphAtWaitNode("sandbox.completed", "concurrent-run");
        signalService.receiveSignal(new WorkflowSignalMessage(1L, 2L, "sandbox.completed", "concurrent-run",
                "concurrent-message", Map.of("status", "ok"), now));
        RuntimeRowLocks locks = new RuntimeRowLocks();
        var instances = locks.wrap(WorkflowInstanceRepository.class, instanceRepository);
        var graph = locks.wrap(WorkflowGraphRunRepository.class, graphRepository);
        var lockingEngine = new GraphWorkflowEngine(templateRepository,
                instances,
                graph,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(9000L)::incrementAndGet,
                clock,
                new WorkflowPublishedReleaseLoader(templateRepository, WorkflowPublishedReleaseFixtures.CODEC, WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        var signals = new WorkflowSignalService(instances, graph, lockingEngine, clock, locks);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var cancel = pool.submit(() -> {
                locks.cancelling.set(true);
                return locks.required(() -> lockingEngine.cancel(1L, 2L, instance.instanceId(), "SYS_USER", "7"));
            });
            assertThat(locks.cancelHasInstance.await(5, TimeUnit.SECONDS)).isTrue();
            var signal = pool.submit(() -> signals.consumeSignal(2L, "sandbox.completed", "concurrent-run", "concurrent-message"));
            assertThat(cancel.get(5, TimeUnit.SECONDS).status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
            assertThat(signal.get(5, TimeUnit.SECONDS).status()).isEqualTo(WorkflowInstanceStatus.CANCELLED);
        }
        assertThat(graphRepository.findConsumedSignals(2L, instance.instanceId())).isEmpty();
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId()))
                .noneMatch(run -> run.nodeKey().equals("after_wait"));
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .anyMatch(event -> event.eventType().equals("SIGNAL_LATE"));
    }

    /** Models database row locks held until transaction end, with a deterministic competing cancellation. */
    private static final class RuntimeRowLocks implements WorkflowRuntimeTransactions {
        private final ReentrantLock instance = new ReentrantLock();
        private final ReentrantLock subscription = new ReentrantLock();
        private final CountDownLatch cancelHasInstance = new CountDownLatch(1);
        private final CountDownLatch signalRequestsInstance = new CountDownLatch(1);
        private final ThreadLocal<Boolean> cancelling = ThreadLocal.withInitial(() -> false);
        private final ThreadLocal<List<ReentrantLock>> held =
                ThreadLocal.withInitial(ArrayList::new);

        @Override
        public <T> T required(Supplier<T> work) {
            try {
                return work.get();
            } finally {
                var acquired = held.get();
                for (int i = acquired.size() - 1; i >= 0; i--) { acquired.get(i).unlock(); }
                held.remove();
            }
        }

        @Override public void requireNoTransaction() { }

        private <T> T wrap(Class<T> contract, T delegate) {
            return contract.cast(Proxy.newProxyInstance(contract.getClassLoader(), new Class<?>[]{contract},
                    (proxy, method, args) -> {
                        if (method.getName().equals("findByIdForUpdate")) {
                            if (!cancelling.get()) { signalRequestsInstance.countDown(); }
                            acquire(instance);
                            if (cancelling.get()) {
                                cancelHasInstance.countDown();
                                if (!signalRequestsInstance.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Signal did not request its instance");
                                }
                            }
                        }
                        if (method.getName().equals("findSignalSubscriptionForUpdate")
                                || method.getName().equals("updateSignalSubscription")) { acquire(subscription); }
                        try {
                            return method.invoke(delegate, args);
                        } catch (InvocationTargetException error) {
                            throw error.getCause();
                        }
                    }));
        }

        private void acquire(ReentrantLock lock) throws InterruptedException {
            if (!lock.tryLock(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Workflow row lock deadlock");
            }
            held.get().add(lock);
        }
    }

    @Test
    void signalCannotReviveCancelledInstance() {
        WorkflowInstance instance = startGraphAtWaitNode("sandbox.completed", "cancelled-run");
        instance.cancel(now);
        instanceRepository.save(instance);
        signalService.receiveSignal(new WorkflowSignalMessage(1L, 2L, "sandbox.completed", "cancelled-run",
                "late", Map.of(), now));
        signalService.consumeSignal(2L, instance.instanceId(), "sandbox.completed", "cancelled-run", "late");
        assertThat(graphRepository.findConsumedSignals(2L, instance.instanceId())).isEmpty();
        assertThat(graphRepository.findEvents(2L, instance.instanceId()))
                .anyMatch(event -> event.eventType().equals("SIGNAL_LATE"));
    }

    @Test
    void consumesSignalThatArrivedBeforeSubscription() {
        signalService.receiveSignal(new WorkflowSignalMessage(
                1L,
                2L,
                "sandbox.completed",
                "run-1001",
                "message-1",
                Map.of("status", "ok"),
                now
        ));
        WorkflowInstance instance = startGraphAtWaitNode("sandbox.completed", "run-1001");

        WorkflowInstance updated = signalService.consumeSignal(2L, "sandbox.completed", "run-1001", "message-1");

        assertThat(updated.status()).isEqualTo(WorkflowInstanceStatus.ACTIVE);
        assertThat(graphRepository.findConsumedSignals(2L, instance.instanceId())).hasSize(1);
    }

    @Test
    void duplicateSignalMessageIsIdempotent() {
        WorkflowSignalMessage message = new WorkflowSignalMessage(
                1L,
                2L,
                "approval.done",
                "approval-1",
                "message-7",
                Map.of("decision", "approve"),
                now
        );

        signalService.receiveSignal(message);
        signalService.receiveSignal(message);

        assertThat(graphRepository.findInboxMessages(2L, "approval.done", "approval-1"))
                .extracting(WorkflowSignalMessage::messageId)
                .containsExactly("message-7");
    }

    @Test
    void signalKeepsImmutableNullablePayloadThroughEarlyInboxAndConsume() {
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("note", new Object());
        assertThatThrownBy(() -> signalService.receiveSignal(new WorkflowSignalMessage(
                1L, 2L, "sandbox.completed", "run-1001", "bad", invalid, now))).isInstanceOf(IllegalArgumentException.class);
        assertThat(graphRepository.findInboxMessages(2L, "sandbox.completed", "run-1001")).isEmpty();
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("nested", nested);
        WorkflowSignalMessage message = new WorkflowSignalMessage(1L, 2L, "sandbox.completed", "run-1001", "message-1", raw, now);
        signalService.receiveSignal(message);
        raw.put("late", true);
        assertThat(graphRepository.findInboxMessages(2L, "sandbox.completed", "run-1001")).singleElement().satisfies(saved -> {
            assertThat(saved.payload().get("nested")).isEqualTo(nested);
            assertThat(saved.payload()).doesNotContainKey("late");
        });
        WorkflowInstance instance = startGraphAtWaitNode("sandbox.completed", "run-1001");
        signalService.consumeSignal(2L, "sandbox.completed", "run-1001", "message-1");
        assertThat(graphRepository.findNodeRuns(2L, instance.instanceId())).filteredOn(run -> run.nodeKey().equals("wait_sandbox"))
                .singleElement().satisfies(run -> {
                    assertThat(run.status()).isEqualTo(WorkflowNodeRunStatus.SUCCEEDED);
                    assertThat(run.outputRefs().get("nested")).isEqualTo(nested);
                });
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).filteredOn(token -> "after_wait".equals(token.targetNodeKey()))
                .singleElement().satisfies(token -> assertThat(token.payloadRefs().get("nested")).isEqualTo(nested));
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).singleElement()
                .satisfies(run -> assertThat(run.inputRefs().get("nested")).isEqualTo(nested));
        int eventCount = graphRepository.findEvents(2L, instance.instanceId()).size();
        int tokenCount = graphRepository.findTokens(2L, instance.instanceId()).size();
        signalService.receiveSignal(message);
        signalService.consumeSignal(2L, "sandbox.completed", "run-1001", "message-1");
        assertThat(graphRepository.findConsumedSignals(2L, instance.instanceId())).hasSize(1);
        assertThat(graphRepository.findEvents(2L, instance.instanceId())).hasSize(eventCount);
        assertThat(graphRepository.findTokens(2L, instance.instanceId())).hasSize(tokenCount);
        assertThat(graphRepository.findReadyNodeRuns(2L, instance.instanceId())).hasSize(1);
    }

    private WorkflowInstance startGraphAtWaitNode(String signalType, String correlationKey) {
        templateRepository.insert(WorkflowNativeRuntimeTestSupport.published(new WorkflowTemplate(null, 1L, 2L, "sandbox_flow", "sandbox_flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.PUBLISHED, null, List.of(
                        node("start", WorkflowNodeType.START, 10),
                        node("wait_sandbox", WorkflowNodeType.WAIT, 20),
                        node("after_wait", WorkflowNodeType.TOOL, 30),
                        node("end", WorkflowNodeType.END, 40)
                ), Map.of(), new WorkflowGraphDefinition(
                        List.of(
                                edge("start_to_wait", "start", "ok", "wait_sandbox"),
                                edge("wait_to_after", "wait_sandbox", "ok", "after_wait"),
                                edge("after_to_end", "after_wait", "ok", "end")
                        ),
                        Map.of(),
                        Map.of()
                ), Map.of(), null, null, Instant.parse("2026-08-25T09:00:00Z"), io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowSignalServiceTest"), java.time.Instant.EPOCH))));
        WorkflowInstance instance = engine.start(new StartGraphWorkflowCommand(1L, 2L, "sandbox_flow", Map.of()));
        WorkflowNodeAttempt attempt = graphRepository.createAttemptForReadyNode(2L, instance.instanceId(), "wait_sandbox");
        engine.acceptAttemptResult(new AcceptWorkflowAttemptResultCommand(
                2L,
                instance.instanceId(),
                attempt.id(),
                new WorkflowNodeExecutionResult.WaitingSignal(
                        signalType,
                        correlationKey,
                        Map.of(),
                        Instant.parse("2026-08-25T10:30:00Z")
                )
        ));
        return instance;
    }

    private WorkflowNodeTemplate node(String nodeKey, WorkflowNodeType nodeType, int sortNo) {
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
                Map.of(),
                Map.of()
        );
    }

    private WorkflowGraphEdge edge(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey) {
        return new WorkflowGraphEdge(edgeKey, sourceNodeKey, sourcePort, targetNodeKey, Map.of());
    }
}
