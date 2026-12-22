package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphRunPayloadContractTest {

    private static final Instant NOW = Instant.parse("2026-08-25T00:00:00Z");
    private static final WorkflowGraphRunEntityConverter CONVERTER = new WorkflowGraphRunEntityConverter(new tools.jackson.databind.json.JsonMapper());

    @ParameterizedTest(name = "{0}")
    @MethodSource("converterPairs")
    void converterRoundTripRetainsNestedNullsInImmutableSnapshots(
            String name, Function<Map<String, Object>, Supplier<Map<String, Object>>> serialize,
            Function<String, Map<String, Object>> readJson
    ) {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("note", null);
        List<Object> items = new ArrayList<>();
        items.add(null);
        Supplier<Map<String, Object>> read = serialize.apply(Map.of("nested", nested, "items", items));
        nested.put("afterWrite", true);
        items.add("afterWrite");

        Map<String, Object> restored = read.get();

        assertThat(restored).containsOnlyKeys("nested", "items");
        assertThat(restored.get("nested")).isNotSameAs(nested);
        assertThat(restored.get("items")).isNotSameAs(items);
        @SuppressWarnings("unchecked")
        Map<String, Object> restoredNested = (Map<String, Object>) restored.get("nested");
        @SuppressWarnings("unchecked")
        List<Object> restoredItems = (List<Object>) restored.get("items");
        assertThat(restoredNested).containsOnlyKeys("note").containsEntry("note", null);
        assertThat(restoredItems).containsExactly((Object) null);
        assertThatThrownBy(() -> restoredNested.put("mutable", true)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> restoredItems.add("mutable")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> restored.put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("converterPairs")
    void converterDistinguishesMissingJsonTextFromJsonNullAndRootNullEntries(
            String name, Function<Map<String, Object>, Supplier<Map<String, Object>>> serialize,
            Function<String, Map<String, Object>> readJson
    ) {
        for (String empty : new String[]{null, "", "  "}) {
            assertThatThrownBy(() -> readJson.apply(empty)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> readJson.apply("null")).isInstanceOf(NullPointerException.class);
        assertThat(readJson.apply("{\"note\":null}")).containsEntry("note", null);
        Map<String, Object> restored = readJson.apply("{\"nested\":{\"note\":null},\"items\":[null]}");
        assertThat(((Map<?, ?>) restored.get("nested")).containsKey("note")).isTrue();
        assertThat(((Map<?, ?>) restored.get("nested")).get("note")).isNull();
        assertThat((List<?>) restored.get("items")).hasSize(1);
        assertThat(((List<?>) restored.get("items")).getFirst()).isNull();
    }

    static Stream<Object[]> converterPairs() {
        return Stream.of(
                pair("node refs", refs -> CONVERTER.toNodeRunEntity(new WorkflowNodeRun(5L, 3L, 4L, "tool", WorkflowNodeType.TOOL,
                                "tool:root", 0, "root", null, null, WorkflowNodeRunStatus.SUCCEEDED, refs, refs, List.of("ok"),
                                Map.of(), Map.of(), null, null, null, null, null, NOW, NOW, NOW, NOW, NOW, 0)),
                        (entity, json) -> { entity.setInputRefsPayload(json); entity.setOutputRefsPayload(json); },
                        entity -> {
                            WorkflowNodeRun run = CONVERTER.toNodeRun(entity);
                            assertThat(run.outputRefs()).isEqualTo(run.inputRefs());
                            assertThatThrownBy(() -> run.outputRefs().put("blocked", true)).isInstanceOf(UnsupportedOperationException.class);
                            return run.inputRefs();
                        }),
                pair("node output only", refs -> CONVERTER.toNodeRunEntity(new WorkflowNodeRun(5L, 3L, 4L, "tool", WorkflowNodeType.TOOL,
                                "tool:root", 0, "root", null, null, WorkflowNodeRunStatus.SUCCEEDED, Map.of(), refs, List.of("ok"),
                                Map.of(), Map.of(), null, null, null, null, null, NOW, NOW, NOW, NOW, NOW, 0)),
                        WorkflowNodeRunEntity::setOutputRefsPayload, entity -> CONVERTER.toNodeRun(entity).outputRefs()),
                pair("attempt direct result", refs -> CONVERTER.toAttemptEntity(new WorkflowNodeAttempt(6L,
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
                0)),
                        WorkflowNodeAttemptEntity::setResultPayload, entity -> CONVERTER.toAttempt(entity).result()),
                pair("token payload", refs -> CONVERTER.toTokenEntity(new WorkflowToken(6L, 3L, 4L, "token", 5L, "tool", "ok", "end",
                                null, null, 0, "root", "CONSUMED", refs, NOW, NOW)),
                        WorkflowTokenEntity::setPayloadRefs, entity -> CONVERTER.toToken(entity).payloadRefs()),
                pair("join arrival payload", refs -> CONVERTER.toJoinArrivalEntity(new WorkflowJoinArrival(6L, 3L, 4L, "join", "join:root",
                                "edge", 5L, "tool", "ok", "token", refs, NOW)),
                        WorkflowJoinArrivalEntity::setPayloadRefs, entity -> CONVERTER.toJoinArrival(entity).payloadRefs()),
                pair("signal payload", refs -> CONVERTER.toSignalInboxEntity(new WorkflowSignalMessage(2L, 3L, "signal", "correlation",
                                "message", refs, NOW), NOW),
                        WorkflowSignalInboxEntity::setPayload, entity -> CONVERTER.toSignalMessage(entity).payload())
        );
    }

    private static <E> Object[] pair(String name, Function<Map<String, Object>, E> write,
                                     BiConsumer<E, String> setJson, Function<E, Map<String, Object>> read) {
        Function<Map<String, Object>, Supplier<Map<String, Object>>> serialize = refs -> {
            E entity = write.apply(refs);
            return () -> read.apply(entity);
        };
        Function<String, Map<String, Object>> readJson = json -> {
            E entity = write.apply(Map.of());
            setJson.accept(entity, json);
            return read.apply(entity);
        };
        return new Object[]{name, serialize, readJson};
    }
}
