package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.BizRef;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.form.WorkflowFormSaveResult;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDataCarrierTest {

    private static final Instant NOW = Instant.parse("2026-08-25T00:00:00Z");

    @ParameterizedTest(name = "{0}")
    @MethodSource("ordinaryRefsCarriers")
    void graphRefsKeepNullableImmutableJsonWhileSharedFormSaveKeepsItsContract(
            String name, Function<Map<String, Object>, Map<String, Object>> construct
    ) {
        assertThatThrownBy(() -> construct.apply(null)).isInstanceOf(NullPointerException.class);
        Map<String, Object> nullable = new LinkedHashMap<>();
        nullable.put("note", null);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        if (name.startsWith("form save")) {
            assertThatThrownBy(() -> construct.apply(nullable)).isInstanceOf(NullPointerException.class);
            assertThat(construct.apply(Map.of("nested", nested)).get("nested")).isSameAs(nested);
            return;
        }
        assertThat(construct.apply(nullable)).containsEntry("note", null);
        Map<String, Object> badKey = new LinkedHashMap<>(); badKey.put(null, "value");
        assertThatThrownBy(() -> construct.apply(badKey)).isInstanceOf(IllegalArgumentException.class);
        Map<String, Object> cycle = new LinkedHashMap<>(); cycle.put("self", cycle);
        assertThatThrownBy(() -> construct.apply(Map.of("cycle", cycle))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> construct.apply(Map.of("pojo", new Object()))).isInstanceOf(IllegalArgumentException.class);
        List<Object> items = new ArrayList<>(); items.add(null);
        Map<String, Object> raw = new LinkedHashMap<>(); raw.put("nested", nested); raw.put("items", items);
        Map<String, Object> snapshot = construct.apply(raw);
        raw.put("late", true); nested.put("later", 2); items.add("later");
        assertThat(snapshot).doesNotContainKey("late");
        assertThat(((Map<?, ?>) snapshot.get("nested")).containsKey("later")).isFalse();
        assertThat((List<?>) snapshot.get("items")).hasSize(1);
        assertThatThrownBy(() -> snapshot.put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
    }

    static Stream<Object[]> ordinaryRefsCarriers() {
        return Stream.of(
                carrier("start", refs -> new StartGraphWorkflowCommand(2L, 3L, "flow", refs).inputRefs()),
                carrier("node input", refs -> nodeRun(refs, Map.of()).inputRefs()),
                carrier("node output", refs -> nodeRun(Map.of(), refs).outputRefs()),
                carrier("execution context", refs -> new WorkflowNodeExecutionContext(3L, 4L, 5L, "tool", WorkflowNodeType.TOOL, refs, Map.of(), Map.of(), 1, java.time.Instant.parse("2026-09-01T00:00:00Z")).inputRefs()),
                carrier("success", refs -> new WorkflowNodeExecutionResult.Succeeded(refs, List.of("ok"), Map.of()).outputRefs()),
                carrier("form submit", refs -> new SubmitGraphFormCommand(3L, 4L, 5L, refs, List.of("ok")).outputRefs()),
                carrier("approval convenience", refs -> new DecideWorkflowApprovalCommand(
                        3L, 4L, 5L, refs, List.of("ok")).outputRefs()),
                carrier("approval canonical", refs -> new DecideWorkflowApprovalCommand(
                        3L, 4L, 5L, refs, List.of("ok"), List.of("SYS_USER:7")).outputRefs()),
                carrier("token", refs -> new WorkflowToken(6L, 3L, 4L, "token", 5L, "tool", "ok", "end",
                        null, null, 0, "root", "CONSUMED", refs, NOW, NOW).payloadRefs()),
                carrier("arrival", refs -> new WorkflowJoinArrival(6L, 3L, 4L, "join", "join:root", "edge",
                        5L, "tool", "ok", "token", refs, NOW).payloadRefs()),
                carrier("form view", refs -> new GraphWorkflowFormView(4L, 5L, "form", "Form", WorkflowNodeType.FORM,
                        WorkflowOwnerType.CUSTOMER, WorkflowNodeRunStatus.READY, "form", 0, true, Map.of(), Map.of(),
                        refs, Map.of(), null, 0).inputRefs()),
                carrier("attempt result", refs -> new WorkflowNodeAttempt(6L,
                3L,
                4L,
                5L,
                1,
                WorkflowNodeAttemptStatus.SUCCEEDED,
                "TOOL",
                null,
                "digest",
                "idempotency",
                null,
                null,
                null,
                null,
                NOW,
                NOW,
                Map.of(),
                refs,
                Map.of(),
                Map.of(),
                NOW,
                NOW,
                0).result()),
                carrier("signal", refs -> new WorkflowSignalMessage(2L, 3L, "signal", "correlation", "message", refs, NOW).payload()),
                carrier("form save canonical", refs -> new WorkflowFormSaveResult(new BizRef("FORM", "7"), refs, false).responseSummary()),
                carrier("form save convenience", refs -> new WorkflowFormSaveResult(new BizRef("FORM", "7"), refs).responseSummary()),
                carrier("form save complete", refs -> WorkflowFormSaveResult.completeWorkflow(new BizRef("FORM", "7"), refs).responseSummary())
        );
    }

    @Test
    void loopSnapshotsDetachNestedDataAndRetainImmutableIterations() {
        Map<String, Object> nested = new LinkedHashMap<>(); nested.put("note", null);
        Map<String, Object> refs = new LinkedHashMap<>(); refs.put("nested", nested);
        Map<String, Map<String, Object>> outputs = new LinkedHashMap<>(); outputs.put("body", refs);
        WorkflowLoopIterationOutput iteration = new WorkflowLoopIterationOutput(1, outputs);
        List<WorkflowLoopIterationOutput> iterations = new ArrayList<>(List.of(iteration));
        WorkflowLoopReduceContext context = new WorkflowLoopReduceContext(3L, 4L, "loop", "reduce", Map.of(), iterations, NOW);
        outputs.put("late", Map.of()); refs.put("late", true); iterations.clear(); nested.put("later", 2);
        assertThat(iteration.nodeOutputs()).containsOnlyKeys("body");
        assertThat(iteration.nodeOutputs().get("body")).containsOnlyKeys("nested");
        assertThat(((Map<?, ?>) iteration.nodeOutputs().get("body").get("nested")).containsKey("later")).isFalse();
        assertThat(context.iterations()).containsExactly(iteration);
        assertThatThrownBy(() -> iteration.nodeOutputs().get("body").put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> context.iterations().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void loopRejectsMissingMapsInvalidNodeKeysAndNullIterationMembers() {
        assertThatThrownBy(() -> new WorkflowLoopIterationOutput(1, null)).isInstanceOf(NullPointerException.class);
        for (String key : new String[]{null, "", " "}) {
            Map<String, Map<String, Object>> outputs = new LinkedHashMap<>();
            outputs.put(key, Map.of());
            assertThatThrownBy(() -> new WorkflowLoopIterationOutput(1, outputs)).isInstanceOf(IllegalArgumentException.class);
        }
        Map<String, Map<String, Object>> outputs = new LinkedHashMap<>();
        outputs.put("body", null);
        assertThatThrownBy(() -> new WorkflowLoopIterationOutput(1, outputs)).isInstanceOf(NullPointerException.class);
        Map<String, Object> invalidKey = new LinkedHashMap<>(); invalidKey.put(null, "value"); outputs.put("body", invalidKey);
        assertThatThrownBy(() -> new WorkflowLoopIterationOutput(1, outputs)).isInstanceOf(IllegalArgumentException.class);
        Map<String, Object> nullable = new LinkedHashMap<>(); nullable.put("note", null); outputs.put("body", nullable);
        assertThat(new WorkflowLoopIterationOutput(1, outputs).nodeOutputs().get("body")).containsEntry("note", null);
        assertThatThrownBy(() -> new WorkflowLoopReduceContext(3L, 4L, "loop", "reduce", Map.of(), null, NOW))
                .isInstanceOf(NullPointerException.class);
        List<WorkflowLoopIterationOutput> iterations = new ArrayList<>();
        iterations.add(null);
        assertThatThrownBy(() -> new WorkflowLoopReduceContext(3L, 4L, "loop", "reduce", Map.of(), iterations, NOW))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void acceptedResultCommandRetainsAlreadyValidatedResult() {
        WorkflowNodeExecutionResult.Succeeded result = new WorkflowNodeExecutionResult.Succeeded(Map.of(), List.of("ok"), Map.of());
        assertThat(new AcceptWorkflowAttemptResultCommand(3L, 4L, 6L, result).result()).isSameAs(result);
        assertThatThrownBy(() -> new AcceptWorkflowAttemptResultCommand(3L, 4L, 6L, null)).isInstanceOf(NullPointerException.class);
    }

    private static Object[] carrier(String name, Function<Map<String, Object>, Map<String, Object>> constructor) {
        return new Object[]{name, constructor};
    }

    private static WorkflowNodeRun nodeRun(Map<String, Object> input, Map<String, Object> output) {
        return new WorkflowNodeRun(5L, 3L, 4L, "tool", WorkflowNodeType.TOOL, "tool:root", 0, "root", null, null,
                WorkflowNodeRunStatus.READY, input, output, List.of(), Map.of(), Map.of(), null, null, null,
                null, null, NOW, null, null, NOW, NOW, 0);
    }
}
