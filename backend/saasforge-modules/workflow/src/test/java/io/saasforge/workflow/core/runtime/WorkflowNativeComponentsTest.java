package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowGraphRunRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowNativeComponentsTest {
    @Test
    void endMapsTypedInputFieldsAndConstantsIntoItsOwnOutput() {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        var template = WorkflowPublishedReleaseFixtures.template(List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("end", WorkflowNodeType.END, Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                        Map.of("name", "total", "type", "NUMBER", "source", "INPUT_FIELD", "path", "amount"),
                        Map.of("name", "label", "type", "STRING", "source", "CONSTANT", "value", "ready")))))),
                List.of(WorkflowPublishedReleaseFixtures.edge("first", "start", "success", "end")));
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(template, false));
        var compiler = new WorkflowGraphCompiler();
        var engine = new GraphWorkflowEngine(templates,
                instances,
                runs,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000)::incrementAndGet,
                Clock.fixed(Instant.parse("2026-09-08T00:00:00Z"), ZoneOffset.UTC),
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
        var instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("amount", 42, "private", "drop")));
        assertThat(instance.status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findNodeRuns(101L, instance.instanceId()).stream().filter(run -> run.nodeKey().equals("end")).findFirst().orElseThrow().outputRefs())
                .containsExactlyInAnyOrderEntriesOf(Map.of("total", 42, "label", "ready"));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"DELAY", "UNTIL"})
    void timerKeepsActivationDeadlineAcrossExecutorDelayAndRestart(String mode) {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        Instant activation = Instant.parse("2026-09-08T00:00:00Z");
        var time = new java.util.concurrent.atomic.AtomicReference<>(activation);
        Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var template = WorkflowPublishedReleaseFixtures.template(List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("wait", WorkflowNodeType.WAIT, Map.of("wait", mode.equals("DELAY") ? Map.of("mode", "DELAY", "delaySeconds", 60)
                        : Map.of("mode", "UNTIL", "until", activation.plusSeconds(60).toString()))),
                WorkflowPublishedReleaseFixtures.node("end", WorkflowNodeType.END, Map.of())),
                List.of(WorkflowPublishedReleaseFixtures.edge("a", "start", "success", "wait"),
                        WorkflowPublishedReleaseFixtures.edge("b", "wait", "success", "end")));
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(template, false));
        var compiler = new WorkflowGraphCompiler();
        var ids = new AtomicLong(8000);
        var loader = new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER);
        var engine = timerEngine(templates, instances, runs, compiler, ids, clock, loader);
        var instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("value", "retained")));
        time.set(activation.plusSeconds(20));
        assertThat(engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10))).isEqualTo(1);
        assertThat(runs.findNextWakeupAt(101L, instance.instanceId())).contains(activation.plusSeconds(60));
        var restarted = timerEngine(templates, instances, runs, compiler, ids, clock, loader);
        time.set(activation.plusSeconds(59));
        assertThat(restarted.expireDueWaits(101L, instance.instanceId(), 10)).isZero();
        time.set(activation.plusSeconds(60));
        assertThat(restarted.expireDueWaits(101L, instance.instanceId(), 10)).isEqualTo(1);
        assertThat(instances.findById(101L, instance.instanceId()).orElseThrow().status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findAttempts(101L, instance.instanceId())).singleElement().satisfies(attempt -> {
            assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED);
            assertThat(attempt.attemptNo()).isEqualTo(1);
            assertThat(attempt.error()).isEmpty();
        });
        assertThat(restarted.expireDueWaits(101L, instance.instanceId(), 10)).isZero();
        assertThat(runs.findNextWakeupAt(101L, instance.instanceId())).isEmpty();
    }

    @Test
    void compiledMappingAppliesToJoinArrivalAndParallelEndsRetainDistinctOutputs() {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        var template = WorkflowPublishedReleaseFixtures.template(List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("join", WorkflowNodeType.JOIN, Map.of()),
                WorkflowPublishedReleaseFixtures.node("fork", WorkflowNodeType.FORK, Map.of()),
                WorkflowPublishedReleaseFixtures.node("left", WorkflowNodeType.END, Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                        Map.of("name", "result", "type", "STRING", "source", "CONSTANT", "value", "left"))))),
                WorkflowPublishedReleaseFixtures.node("right", WorkflowNodeType.END, Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(
                        Map.of("name", "result", "type", "STRING", "source", "CONSTANT", "value", "right")))))),
                List.of(WorkflowPublishedReleaseFixtures.edge("a", "start", "success", "join"),
                        WorkflowPublishedReleaseFixtures.edge("b", "join", "success", "fork"),
                        WorkflowPublishedReleaseFixtures.edge("c", "fork", "left", "left"),
                        WorkflowPublishedReleaseFixtures.edge("d", "fork", "right", "right")));
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(template, false, raw -> {
            Map<String, Object> entry = new java.util.LinkedHashMap<>();
            entry.put("targetSegments", List.of("mapped")); entry.put("sourceSegments", List.of("amount"));
            entry.put("required", true); entry.put("sourceType", "NUMBER"); entry.put("sourceElementType", null);
            entry.put("sourceNullable", false); entry.put("targetType", "NUMBER"); entry.put("targetElementType", null);
            entry.put("targetNullable", false);
            WorkflowPublishedReleaseFixtures.map(raw.get("edgeInputMappings")).put("a", Map.of("mode", "MAPPED", "entries", List.of(entry)));
        }));
        var compiler = new WorkflowGraphCompiler();
        var engine = timerEngine(templates, instances, runs, compiler, new AtomicLong(8000),
                Clock.fixed(Instant.parse("2026-09-08T00:00:00Z"), ZoneOffset.UTC),
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER));
        var instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("amount", 42, "private", "drop")));
        assertThat(runs.findJoinArrivals(101L, instance.instanceId(), WorkflowIterationPath.activationKey("join", WorkflowIterationPath.ROOT)))
                .singleElement().satisfies(arrival -> assertThat(arrival.payloadRefs()).containsExactlyEntriesOf(Map.of("mapped", 42)));
        assertThat(runs.findNodeRuns(101L, instance.instanceId())).filteredOn(run -> run.nodeType() == WorkflowNodeType.END)
                .extracting(WorkflowNodeRun::outputRefs).containsExactlyInAnyOrder(Map.of("result", "left"), Map.of("result", "right"));
        assertThat(instances.findById(101L, instance.instanceId()).orElseThrow().status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
    }

    private GraphWorkflowEngine timerEngine(InMemoryWorkflowTemplateRepository templates,
            InMemoryWorkflowInstanceRepository instances, InMemoryWorkflowGraphRunRepository runs,
            WorkflowGraphCompiler compiler, AtomicLong ids, Clock clock, WorkflowPublishedReleaseLoader loader) {
        return new GraphWorkflowEngine(templates,
                instances,
                runs,
                new WorkflowWaitNodeExecutorResolver(clock),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                ids::incrementAndGet,
                clock,
                loader,
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                WorkflowNativeConditionEvaluator.unavailable());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void graphExecutesPublishedConditionAndKeepsMultipleEndIdentities(boolean decision) {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        var t = WorkflowPublishedReleaseFixtures.template(List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("gate", WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1))),
                WorkflowPublishedReleaseFixtures.node("yesEnd", WorkflowNodeType.END, Map.of()),
                WorkflowPublishedReleaseFixtures.node("noEnd", WorkflowNodeType.END, Map.of())),
                List.of(WorkflowPublishedReleaseFixtures.edge("a", "start", "success", "gate"),
                        WorkflowPublishedReleaseFixtures.edge("b", "gate", "yes", "yesEnd"),
                        WorkflowPublishedReleaseFixtures.edge("c", "gate", "no", "noEnd")));
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(t, true, wire -> {
            var conditions = WorkflowPublishedReleaseFixtures.map(wire.get("conditions"));
            WorkflowPublishedReleaseFixtures.map(conditions.get("gate")).put("defaultPort", "no");
        }));
        var compiler = new WorkflowGraphCompiler();
        var evaluator = new WorkflowNativeConditionEvaluator((plan, request) -> new io.saasforge.expression.model.ExpressionEvaluationResult(
                ((Map<?, ?>) request.context().get("input")).get("ok"),
                new io.saasforge.expression.model.ExpressionEvaluationReceipt("test", "v1", "v1", "x", "x", 0, "SUCCEEDED")));
        var engine = new GraphWorkflowEngine(templates,
                instances,
                runs,
                io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver.empty(),
                io.saasforge.workflow.port.approval.WorkflowApprovalCandidateResolver.staticSnapshot(),
                io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier.noop(),
                WorkflowLoopReducerRegistry.empty(),
                new AtomicLong(8000)::incrementAndGet,
                Clock.fixed(Instant.parse("2026-09-08T00:00:00Z"), ZoneOffset.UTC),
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER),
                io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct(),
                evaluator);
        var instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("ok", decision)));
        assertThat(instance.status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findNodeRuns(101L, instance.instanceId()).stream().filter(run -> run.nodeType() == WorkflowNodeType.END)
                .map(WorkflowNodeRun::nodeKey)).containsExactly(decision ? "yesEnd" : "noEnd");
    }

    @Test
    void signalValidatesSchemaAndCompletesOnlyTheLatestAttemptOnce() {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        var schema = Map.<String, Object>of("type", "object", "properties", Map.of("ok", Map.of("type", "boolean")),
                "required", List.of("ok"), "additionalProperties", false);
        var t = WorkflowPublishedReleaseFixtures.template(List.of(
                WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("wait", WorkflowNodeType.WAIT, Map.of("wait", Map.of(
                        "mode", "SIGNAL", "signalType", "receipt", "inputSchema", schema, "timeoutSeconds", 60))),
                WorkflowPublishedReleaseFixtures.node("end", WorkflowNodeType.END, Map.of())),
                List.of(WorkflowPublishedReleaseFixtures.edge("a", "start", "success", "wait"),
                        WorkflowPublishedReleaseFixtures.edge("b", "wait", "success", "end")));
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(t, false));
        var compiler = new WorkflowGraphCompiler();
        var clock = Clock.fixed(Instant.parse("2026-09-08T00:00:00Z"), ZoneOffset.UTC);
        var engine = timerEngine(templates, instances, runs, compiler, new AtomicLong(8000), clock,
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER));
        var instance = engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10));
        var subscription = runs.findSignalSubscriptions(101L, instance.instanceId()).getFirst();
        assertThat(subscription.correlationKey()).isEqualTo("workflow:" + instance.instanceId() + ":node:" + subscription.nodeRunId());
        var signals = new WorkflowSignalService(instances, runs, engine, clock, io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct());
        signals.receiveSignal(new io.saasforge.workflow.core.signal.WorkflowSignalMessage(11L, 101L, "receipt", subscription.correlationKey(), "invalid", Map.of("ok", "yes"), clock.instant()));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> signals.consumeSignal(101L, instance.instanceId(), "receipt", subscription.correlationKey(), "invalid"))
                .isInstanceOf(IllegalArgumentException.class);
        signals.receiveSignal(new io.saasforge.workflow.core.signal.WorkflowSignalMessage(11L, 101L, "receipt", subscription.correlationKey(), "valid", Map.of("ok", true), clock.instant()));
        signals.consumeSignal(101L, instance.instanceId(), "receipt", subscription.correlationKey(), "valid");
        signals.consumeSignal(101L, instance.instanceId(), "receipt", subscription.correlationKey(), "valid");
        assertThat(instances.findById(101L, instance.instanceId()).orElseThrow().status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(runs.findAttempts(101L, instance.instanceId())).singleElement().satisfies(attempt -> assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED));
        assertThat(runs.findNodeRuns(101L, instance.instanceId()).stream().filter(run -> run.nodeType() == WorkflowNodeType.END)).hasSize(1);
    }

    @Test
    void cancelledTimerCannotResumeOrCreateAnotherEnd() {
        var scenario = waitScenario(Map.of("mode", "DELAY", "delaySeconds", 30));
        var instance = scenario.engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        scenario.engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10));
        scenario.engine.cancel(11L, 101L, instance.instanceId(), "SYS_USER", "1001");
        scenario.time.set(scenario.time.get().plusSeconds(60));
        assertThat(scenario.engine.expireDueWaits(101L, instance.instanceId(), 10)).isZero();
        assertThat(scenario.runs.findNextWakeupAt(101L, instance.instanceId())).isEmpty();
        assertThat(scenario.runs.findAttempts(101L, instance.instanceId())).singleElement().satisfies(attempt ->
                assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.CANCELLED));
        assertThat(scenario.runs.findNodeRuns(101L, instance.instanceId())).noneMatch(run -> run.nodeType() == WorkflowNodeType.END);
    }

    @Test
    void pastUntilCompletesNormallyWithoutSchedulingRetry() {
        var scenario = waitScenario(Map.of("mode", "UNTIL", "until", "2026-09-07T23:00:00Z"));
        var instance = scenario.engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of("value", 1)));
        scenario.engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10));
        assertThat(scenario.instances.findById(101L, instance.instanceId()).orElseThrow().status()).isEqualTo(WorkflowInstanceStatus.COMPLETED);
        assertThat(scenario.runs.findNextWakeupAt(101L, instance.instanceId())).isEmpty();
        assertThat(scenario.runs.findAttempts(101L, instance.instanceId())).singleElement().satisfies(attempt ->
                assertThat(attempt.status()).isEqualTo(WorkflowNodeAttemptStatus.SUCCEEDED));
    }

    @Test
    void newerCancelledAttemptPreventsOldTimerRecoveryAndWakeup() {
        var scenario = waitScenario(Map.of("mode", "DELAY", "delaySeconds", 30));
        var instance = scenario.engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        scenario.engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10));
        var first = scenario.runs.findAttempts(101L, instance.instanceId()).getFirst();
        scenario.runs.insertAttempt(new WorkflowNodeAttempt(first.id() + 100,
                first.tenantId(),
                first.workflowInstanceId(),
                first.nodeRunId(),
                2,
                WorkflowNodeAttemptStatus.CANCELLED,
                first.executorType(),
                first.executorRef(),
                first.inputDigest(),
                "new-cancelled",
                null,
                null,
                null,
                null,
                null,
                scenario.time.get(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                scenario.time.get(),
                scenario.time.get(),
                0));
        scenario.time.set(scenario.time.get().plusSeconds(60));
        assertThat(scenario.engine.expireDueWaits(101L, instance.instanceId(), 10)).isZero();
        assertThat(scenario.runs.findNextWakeupAt(101L, instance.instanceId())).isEmpty();
        assertThat(scenario.runs.findNodeRuns(101L, instance.instanceId())).noneMatch(run -> run.nodeType() == WorkflowNodeType.END);
    }

    @Test
    void signalAtDeadlineUsesTimeoutExitOnce() {
        var scenario = waitScenario(Map.of("mode", "SIGNAL", "signalType", "receipt", "inputSchema", Map.of(),
                "timeoutSeconds", 30, "timeoutPort", "timeout"));
        var instance = scenario.engine.start(new StartGraphWorkflowCommand(11L, 101L, "flow", Map.of()));
        scenario.engine.executeReadyNodes(new ExecuteReadyGraphNodesCommand(101L, instance.instanceId(), 10));
        var sub = scenario.runs.findSignalSubscriptions(101L, instance.instanceId()).getFirst();
        var signals = new WorkflowSignalService(scenario.instances, scenario.runs, scenario.engine, scenario.clock, io.saasforge.workflow.port.WorkflowRuntimeTransactions.direct());
        scenario.time.set(scenario.time.get().plusSeconds(30));
        signals.receiveSignal(new io.saasforge.workflow.core.signal.WorkflowSignalMessage(11L, 101L, "receipt", sub.correlationKey(), "late",
                Map.of(), scenario.time.get()));
        signals.consumeSignal(101L, instance.instanceId(), "receipt", sub.correlationKey(), "late");
        assertThat(scenario.runs.findNodeRuns(101L, instance.instanceId()).stream().filter(run -> run.nodeType() == WorkflowNodeType.END)
                .map(WorkflowNodeRun::nodeKey)).containsExactly("timedOut");
        assertThat(scenario.runs.findSignalSubscriptions(101L, instance.instanceId())).singleElement().satisfies(subscription ->
                assertThat(subscription.status()).isEqualTo("TIMED_OUT"));
        assertThat(scenario.engine.expireDueWaits(101L, instance.instanceId(), 10)).isZero();
    }

    @Test
    void malformedWaitAndEndDeclarationsAreRejected() {
        for (Map<String, Object> wait : List.of(Map.<String, Object>of("mode", "DELAY", "delaySeconds", 0),
                Map.<String, Object>of("mode", "DELAY", "delaySeconds", 1.5),
                Map.<String, Object>of("mode", "UNTIL", "until", "2026-09-08T01:00:00"),
                Map.<String, Object>of("mode", "DELAY", "delaySeconds", 1, "conditionKey", "ignored"))) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> WorkflowWaitConfig.parse(Map.of("wait", wait))).isInstanceOf(RuntimeException.class);
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> io.saasforge.workflow.core.graph.WorkflowEndConfig.parse(Map.of("end", Map.of(
                "mode", "CUSTOM", "fields", List.of(Map.of("name", "value", "type", "NUMBER", "source", "CONSTANT", "value", "wrong"))))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private WaitScenario waitScenario(Map<String, Object> wait) {
        var templates = new InMemoryWorkflowTemplateRepository();
        var instances = new InMemoryWorkflowInstanceRepository();
        var runs = new InMemoryWorkflowGraphRunRepository();
        var time = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-09-08T00:00:00Z"));
        Clock clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var nodes = new java.util.ArrayList<>(List.of(WorkflowPublishedReleaseFixtures.node("start", WorkflowNodeType.START, Map.of()),
                WorkflowPublishedReleaseFixtures.node("wait", WorkflowNodeType.WAIT, Map.of("wait", wait)),
                WorkflowPublishedReleaseFixtures.node("end", WorkflowNodeType.END, Map.of())));
        var edges = new java.util.ArrayList<>(List.of(WorkflowPublishedReleaseFixtures.edge("a", "start", "success", "wait"),
                WorkflowPublishedReleaseFixtures.edge("b", "wait", "success", "end")));
        if (wait.containsKey("timeoutPort")) {
            nodes.add(WorkflowPublishedReleaseFixtures.node("timedOut", WorkflowNodeType.END, Map.of()));
            edges.add(WorkflowPublishedReleaseFixtures.edge("c", "wait", "timeout", "timedOut"));
        }
        templates.insert(WorkflowPublishedReleaseFixtures.compiled(WorkflowPublishedReleaseFixtures.template(nodes, edges), false));
        var compiler = new WorkflowGraphCompiler();
        return new WaitScenario(timerEngine(templates, instances, runs, compiler, new AtomicLong(8000), clock,
                new WorkflowPublishedReleaseLoader(templates,
                WorkflowPublishedReleaseFixtures.CODEC,
                WorkflowPublishedReleaseFixtures.HASHER)),
                instances, runs, time, clock);
    }

    private record WaitScenario(GraphWorkflowEngine engine, InMemoryWorkflowInstanceRepository instances,
            InMemoryWorkflowGraphRunRepository runs, java.util.concurrent.atomic.AtomicReference<Instant> time, Clock clock) { }

    @Test
    void runtimeSnapshotsRetainDeclaredNullAndDetachMutableNestedInput() {
        var nullable = new java.util.LinkedHashMap<String, Object>();
        var nested = new java.util.LinkedHashMap<String, Object>();
        nested.put("note", null);
        nullable.put("note", null);
        nullable.put("nested", nested);
        var command = new StartGraphWorkflowCommand(11L, 101L, "flow", nullable);
        var result = new WorkflowNodeExecutionResult.Succeeded(nullable, List.of("success"), Map.of());
        nested.put("changed", true);
        assertThat(command.inputRefs()).containsEntry("note", null);
        assertThat(result.outputRefs()).containsEntry("note", null);
        assertThat(((Map<?, ?>) result.outputRefs().get("nested")).containsKey("changed")).isFalse();
        var declaration = new java.util.LinkedHashMap<String, Object>();
        declaration.put("name", "note"); declaration.put("type", "STRING"); declaration.put("source", "CONSTANT");
        declaration.put("nullable", true); declaration.put("value", null);
        var end = io.saasforge.workflow.core.graph.WorkflowEndConfig.parse(Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(declaration))));
        assertThat(end.evaluate(Map.of())).containsEntry("note", null);
    }

}
