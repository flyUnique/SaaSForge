package io.saasforge.workflow.adapter.json;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.graph.WorkflowCompiledWire;
import io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowCompiledWireTest {
    private final WorkflowCompiledWire wire = new WorkflowCompiledWire(WorkflowConditionCompilerTest.HASHER);
    private final JacksonWorkflowCompiledPayloadCodec codec = new JacksonWorkflowCompiledPayloadCodec(new tools.jackson.databind.json.JsonMapper(), WorkflowConditionCompilerTest.HASHER);

    @Test
    void restoresTypedPlansGraphFactsAndMappingsWithoutAuthorTemplateOrCompilers() {
        var snapshot = wire.read(WorkflowCompiledWireFixtures.raw());
        assertThat(snapshot.startNodeKey()).isEqualTo("start");
        assertThat(snapshot.endNodeKeys()).containsExactly("end");
        assertThat(snapshot.edges()).extracting(edge -> edge.edgeKey()).containsExactly("a", "b");
        var condition = (CompiledWorkflowCondition.Native) snapshot.conditions().get("gate");
        assertThat(condition.rules().getFirst().plan()).isEqualTo(WorkflowCompiledWireFixtures.plan());
        assertThat(condition.defaultPort()).isNull();
        assertThat(snapshot.edgeInputMappings().get("a").mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.MAPPED);
        assertThat(snapshot.edgeInputMappings().get("a").entries().getFirst().sourceSegments()).containsExactly("ok");
        assertThatThrownBy(() -> snapshot.conditions().clear()).isInstanceOf(UnsupportedOperationException.class);
        Map<String, Object> written = wire.write(snapshot);
        Map<String, Object> expected = new LinkedHashMap<>(WorkflowCompiledWireFixtures.raw());
        expected.remove("extensions");
        assertThat(written).isEqualTo(expected);
    }

    @Test
    void rejectsUnknownAndMissingFieldsAtEveryNestedExecutionObjectWithSafeError() {
        for (String path : List.of("graph", "graph/edges/0", "conditions/gate", "conditions/gate/rules/0",
                "conditions/gate/rules/0/definition", "conditions/gate/rules/0/contextSchemaSnapshot",
                "conditions/gate/rules/0/contextSchemaSnapshot/fields/0", "conditions/gate/rules/0/policySnapshot",
                "conditions/gate/rules/0/policySnapshot/hardLimits", "edgeInputMappings/a", "edgeInputMappings/a/entries/0", "release")) {
            Map<String, Object> original = copy();
            List<String> keys = new ArrayList<>(objectAt(original, path).keySet());
            for (String key : keys) {
                invalid(raw -> objectAt(raw, path).remove(key));
            }
            invalid(raw -> objectAt(raw, path).put("SECRET unknown", "SECRET value"));
        }
    }

    @Test
    void rejectsNonIntegralVersionsDurationsPrioritiesOrderingAndModeMixtures() {
        for (Object value : List.of(BigDecimal.ONE, 1D, 1F, "1", true)) {
            invalid(raw -> objectAt(raw, "conditions/gate").put("schemaVersion", value));
            invalid(raw -> objectAt(raw, "conditions/gate/rules/0").put("priority", value));
        }
        invalid(raw -> objectAt(raw, "conditions/gate").put("schemaVersion", 0));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0").put("priority", Long.MAX_VALUE));
        for (Object value : List.of(0, -1, "50", 50D, new BigDecimal("50"), Long.MAX_VALUE)) {
            invalid(raw -> objectAt(raw, "conditions/gate/rules/0/policySnapshot/hardLimits").put("aviatorTimeoutMs", value));
        }
        invalid(raw -> objectAt(raw, "conditions/gate").put("conditionKey", "legacy"));
        invalid(raw -> objectAt(raw, "conditions/gate").put("executionMode", "LEGACY"));
        invalid(raw -> objectAt(raw, "conditions/gate").put("mode", "UNKNOWN"));
        invalid(raw -> objectAt(raw, "conditions/gate").put("defaultPort", "target"));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0").put("portKey", "end"));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0/policySnapshot").put("allowedFunctions", List.of("include", "exists", "contains")));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0/policySnapshot").put("allowedFunctions", List.of("contains", "contains")));
        invalid(raw -> objectAt(raw, "graph").put("endNodeKeys", List.of("end", "end")));
        invalid(raw -> objectAt(raw, "graph").put("edges", List.of(objectAt(raw, "graph/edges/1"), objectAt(raw, "graph/edges/0"))));
        invalid(raw -> objectAt(raw, "edgeInputMappings").remove("b"));
        invalid(raw -> objectAt(raw, "edgeInputMappings/a/entries/0").put("sourceType", "SECRET"));
        invalid(raw -> objectAt(raw, "edgeInputMappings/a").put("mode", "PASSTHROUGH"));
    }

    @Test
    void validatesPlanDigestsRestrictedSchemaAndGraphDigestIndependentlyOfContentHash() {
        for (String field : List.of("normalizedExpressionDigest", "contextSchemaDigest", "policyDigest", "functionRegistryDigest")) {
            invalid(raw -> objectAt(raw, "conditions/gate/rules/0").put(field, "sha256:" + "b".repeat(64)));
        }
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot/fields/0").put("path", "principal.id"));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot/fields/0").put("nullable", true));
        invalid(raw -> objectAt(raw, "conditions/gate/rules/0/definition").put("source", "SECRET source"));
        Map<String, Object> raw = copy();
        objectAt(raw, "graph").put("graphDigest", "sha256:" + "b".repeat(64));
        assertSafe(() -> wire.read(raw));
    }

    @Test
    void rejectsDuplicateRulesFieldsAndNoncanonicalMappingOrderAfterRehash() {
        invalid(raw -> {
            Map<String, Object> first = objectAt(raw, "conditions/gate/rules/0");
            Map<String, Object> duplicate = new LinkedHashMap<>(first);
            duplicate.put("priority", 2);
            objectAt(raw, "conditions/gate").put("rules", List.of(first, duplicate));
        });
        invalid(raw -> {
            Map<String, Object> first = objectAt(raw, "conditions/gate/rules/0");
            Map<String, Object> duplicate = new LinkedHashMap<>(first);
            duplicate.put("ruleKey", "another");
            objectAt(raw, "conditions/gate").put("rules", List.of(first, duplicate));
        });
        invalid(raw -> {
            Map<String, Object> first = objectAt(raw, "conditions/gate/rules/0");
            Map<String, Object> later = new LinkedHashMap<>(first);
            later.put("priority", 2); later.put("ruleKey", "another");
            objectAt(raw, "conditions/gate").put("rules", List.of(later, first));
        });
        invalid(raw -> {
            Map<String, Object> schema = objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot");
            List<Object> fields = new ArrayList<>((List<?>) schema.get("fields"));
            fields.add(fields.getLast()); schema.put("fields", fields); rehashSchema(raw);
        });
        invalid(raw -> {
            Map<String, Object> schema = objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot");
            List<Object> fields = new ArrayList<>((List<?>) schema.get("fields"));
            java.util.Collections.swap(fields, 0, 1); schema.put("fields", fields); rehashSchema(raw);
        });
        invalid(raw -> {
            Map<String, Object> first = objectAt(raw, "edgeInputMappings/a/entries/0");
            Map<String, Object> earlier = new LinkedHashMap<>(first); earlier.put("targetSegments", List.of("aaa"));
            objectAt(raw, "edgeInputMappings/a").put("entries", List.of(first, earlier));
        });
        invalid(raw -> objectAt(raw, "edgeInputMappings/a").put("entries", List.of(
                objectAt(raw, "edgeInputMappings/a/entries/0"), objectAt(raw, "edgeInputMappings/a/entries/0"))));
    }

    @Test
    void rejectsRestrictedContextFactsEvenWithSelfConsistentExpressionDigests() {
        for (Consumer<Map<String, Object>> change : List.<Consumer<Map<String, Object>>>of(
                field -> field.put("path", "principal.id"), field -> field.put("nullable", true),
                field -> field.put("required", false), field -> field.put("type", "NUMBER"),
                field -> field.put("dataClassification", "SENSITIVE"))) {
            invalid(raw -> { change.accept(objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot/fields/0")); rehashSchema(raw); });
        }
        invalid(raw -> {
            Map<String, Object> schema = objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot");
            schema.put("fields", List.of(objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot/fields/2")));
            rehashSchema(raw);
        });
    }

    @Test
    void rejectsObjectInputFromSharedReaderWithSelfConsistentPlanDigests() {
        Map<String, Object> raw = inputPlanRaw("OBJECT", null);
        assertSafe(() -> wire.read(raw));
    }

    @Test
    void rejectsObjectInputFromJacksonDecodeWithRecomputedContentHash() {
        Map<String, Object> envelope = envelope(inputPlanRaw("OBJECT", null));
        assertSafe(() -> codec.decodePublished(envelope));
    }

    @Test
    void roundTripsEveryScalarAndScalarListInputThroughSharedReaderAndJackson() {
        for (String scalar : List.of("BOOLEAN", "NUMBER", "STRING")) {
            for (boolean list : List.of(false, true)) {
                String type = list ? "LIST" : scalar;
                Map<String, Object> raw = inputPlanRaw(type, list ? scalar : null);
                var snapshot = wire.read(raw);
                var condition = (CompiledWorkflowCondition.Native) snapshot.conditions().get("gate");
                var field = condition.rules().getFirst().plan().contextSchemaSnapshot().fields().get(2);
                assertThat(field.path()).isEqualTo("input.ok");
                assertThat(field.type()).isEqualTo(ExpressionValueType.valueOf(type));
                assertThat(field.elementType()).isEqualTo(list ? ExpressionValueType.valueOf(scalar) : null);
                var release = codec.decodePublished(envelope(raw));
                assertThat(wire.read(release.compiledPayload())).isEqualTo(snapshot);
                assertThat(codec.decodePublished(codec.encode(release))).isEqualTo(release);
            }
        }
    }

    private Map<String, Object> inputPlanRaw(String type, String elementType) {
        Map<String, Object> raw = copy();
        Map<String, Object> field = objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot/fields/2");
        assertThat(field.get("path")).isEqualTo("input.ok");
        field.put("type", type);
        field.put("elementType", elementType);
        String source = "exists(input.ok)";
        objectAt(raw, "conditions/gate/rules/0/definition").put("source", source);
        objectAt(raw, "conditions/gate/rules/0").put("normalizedExpressionDigest",
                new ExpressionDigestService().normalizedExpressionDigest(source));
        rehashSchema(raw);
        return raw;
    }

    private Map<String, Object> envelope(Map<String, Object> raw) {
        String contentHash = WorkflowConditionCompilerTest.HASHER.releaseHash(WorkflowCompiledWireFixtures.AUTHORING, raw);
        Map<String, Object> envelope = new LinkedHashMap<>(raw);
        envelope.put("schemaVersion", 1);
        envelope.put("release", Map.of("authoringDigest", WorkflowCompiledWireFixtures.AUTHORING, "contentHash", contentHash));
        return envelope;
    }

    @Test
    void restoresExplicitRootMappingAndListElementTypes() {
        Map<String, Object> raw = copy();
        Map<String, Object> entry = objectAt(raw, "edgeInputMappings/a/entries/0");
        entry.put("sourceType", "OBJECT"); entry.put("targetType", "OBJECT"); entry.put("sourceSegments", List.of());
        assertThat(wire.read(raw).edgeInputMappings().get("a").entries().getFirst().sourceSegments()).isEmpty();
        entry.put("sourceType", "LIST"); entry.put("targetType", "LIST"); entry.put("sourceSegments", List.of("names"));
        entry.put("sourceElementType", "STRING"); entry.put("targetElementType", "STRING");
        assertThat(wire.read(raw).edgeInputMappings().get("a").entries().getFirst().sourceElementType())
                .isEqualTo(io.saasforge.workflow.core.graph.WorkflowDataType.STRING);
        Map<String, Object> schema = objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot");
        List<Object> fields = new ArrayList<>((List<?>) schema.get("fields"));
        fields.add(2, Map.of("path", "input.names", "type", "LIST", "elementType", "STRING", "nullable", true,
                "required", false, "dataClassification", "PERSONAL"));
        schema.put("fields", fields); rehashSchema(raw);
        var condition = (CompiledWorkflowCondition.Native) wire.read(raw).conditions().get("gate");
        var field = condition.rules().getFirst().plan().contextSchemaSnapshot().fields().get(2);
        assertThat(field.elementType()).isEqualTo(io.saasforge.expression.schema.ExpressionValueType.STRING);
        assertThat(field.nullable()).isTrue(); assertThat(field.required()).isFalse();
        assertThat(field.dataClassification()).isEqualTo("PERSONAL");
    }

    private void rehashSchema(Map<String, Object> raw) {
        var schema = new tools.jackson.databind.json.JsonMapper().convertValue(objectAt(raw, "conditions/gate/rules/0/contextSchemaSnapshot"),
                io.saasforge.expression.schema.ExpressionContextSchema.class);
        objectAt(raw, "conditions/gate/rules/0").put("contextSchemaDigest",
                new io.saasforge.expression.application.ExpressionDigestService().contextSchemaDigest(schema));
    }

    @Test
    void rejectsRootDecimalVersionsAndReturnsFixedNoCauseErrorFromCodec() {
        Map<String, Object> raw = copy();
        var release = new io.saasforge.workflow.core.graph.CompiledWorkflowRelease(raw,
                WorkflowConditionCompilerTest.HASHER.releaseHash(WorkflowCompiledWireFixtures.AUTHORING, raw));
        for (Object version : List.of(1D, 1F, BigDecimal.ONE, "1")) {
            Map<String, Object> envelope = new LinkedHashMap<>(codec.encode(release));
            envelope.put("schemaVersion", version);
            assertSafe(() -> codec.decodePublished(envelope));
        }
    }

    private void invalid(Consumer<Map<String, Object>> change) {
        Map<String, Object> raw = copy();
        change.accept(raw);
        Map<String, Object> graph = objectAt(raw, "graph");
        if (graph.containsKey("graphDigest")) {
            graph.remove("graphDigest");
            graph.put("graphDigest", WorkflowConditionCompilerTest.HASHER.graphDigest(graph));
        }
        assertSafe(() -> wire.read(raw));
    }
    private void assertSafe(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Compiled workflow payload is invalid").hasNoCause()
                .satisfies(error -> assertThat(error.getSuppressed()).isEmpty());
    }
    private Map<String, Object> copy() {
        return new tools.jackson.databind.json.JsonMapper().convertValue(WorkflowCompiledWireFixtures.raw(), new TypeReference<>() { });
    }
    @SuppressWarnings("unchecked")
    private Map<String, Object> objectAt(Map<String, Object> raw, String path) {
        Object current = raw;
        for (String segment : path.split("/")) {
            current = current instanceof List<?> list ? list.get(Integer.parseInt(segment)) : ((Map<String, Object>) current).get(segment);
        }
        return (Map<String, Object>) current;
    }
}
