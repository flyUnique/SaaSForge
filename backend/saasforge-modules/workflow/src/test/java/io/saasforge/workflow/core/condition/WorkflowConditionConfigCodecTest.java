package io.saasforge.workflow.core.condition;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowConditionConfigCodecTest {
    private final WorkflowConditionConfigCodec codec = new WorkflowConditionConfigCodec();

    @Test
    void discriminatesOnlyConditionNodesAndStrictIntegralVersionOne() {
        assertThat(codec.decodeNative(node(Map.of()))).isEmpty();
        assertThat(codec.decodeNative(node(Map.of("condition", Map.of("mode", "EXCLUSIVE"))))).isEmpty();
        assertThat(codec.decodeNative(node(Map.of("condition", "legacy")))).isEmpty();
        assertThat(codec.decodeNative(new WorkflowNodeTemplate("tool", "tool", WorkflowNodeType.TOOL,
                WorkflowOwnerType.PLATFORM, "", 0, true, Map.of(), Map.of(),
                Map.of("condition", Map.of("schemaVersion", "bogus")), Map.of()))).isEmpty();
        for (Object version : List.of((byte) 1, (short) 1, 1, 1L, BigInteger.ONE)) {
            Map<String, Object> config = condition(List.of());
            config.put("schemaVersion", version);
            assertThat(codec.decodeNative(node(Map.of("condition", config)))).isPresent();
        }
        List<Object> invalid = new ArrayList<>(List.of(true, "1", BigDecimal.ONE, 1D, 1F, 2, new OddNumber()));
        invalid.add(null);
        for (Object version : invalid) {
            Map<String, Object> config = condition(List.of());
            config.put("schemaVersion", version);
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", config))))
                    .isInstanceOf(WorkflowConditionValidationException.class)
                    .satisfies(error -> assertThat(((WorkflowConditionValidationException) error).problems())
                            .extracting(problem -> problem.code().wireCode())
                            .containsExactly("WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED"));
        }
    }

    @Test
    void projectsOnlyActiveFactsAndPreservesAuthorSnapshotsAndOriginalIndices() {
        Map<String, Object> builder = rule("second", 5);
        builder.put("authoringMode", "BUILDER");
        builder.put("builderDefinition", Map.of("field", "input.ok", "operator", "EXISTS"));
        builder.put("expression", Map.of("providerCode", "OTHER", "providerContractVersion", "2",
                "dialectVersion", "D", "source", List.of("forged")));
        Map<String, Object> expression = rule("first", -2);
        expression.put("builderDefinition", new OddNumber());
        Map<String, Object> config = condition(List.of(builder, expression));
        config.put("future", Map.of("source", "inert"));
        WorkflowNodeTemplate node = node(Map.of("condition", config, "description", " untouched "));
        Map<String, Object> before = node.config();
        WorkflowConditionDefinition definition = codec.decodeNative(node).orElseThrow();
        assertThat(definition.rules()).extracting(WorkflowConditionRule::ruleKey).containsExactly("first", "second");
        assertThat(definition.rules()).extracting(WorkflowConditionRule::authorIndex).containsExactly(1, 0);
        assertThat(definition.rules().get(1).source()).isNull();
        assertThat(node.config()).isEqualTo(before).containsEntry("description", " untouched ");
    }

    @Test
    void rejectsNativeConditionsMixedWithLegacyStrategyKeys() {
        assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(List.of(rule("native", 1))),
                "conditionKey", "old-strategy")))).isInstanceOf(WorkflowConditionValidationException.class);
    }

    @Test
    void gathersIndependentStructuralErrorsInAuthorOrderWithoutEchoingInvalidKeys() {
        Map<String, Object> invalid = rule(" secret ", BigDecimal.ONE);
        invalid.put("portKey", " bad ");
        Map<String, Object> duplicate = rule("same", 2);
        assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition",
                condition(List.of(invalid, duplicate, duplicate))))))
                .isInstanceOf(WorkflowConditionValidationException.class)
                .satisfies(error -> {
                    List<WorkflowConditionProblem> problems = ((WorkflowConditionValidationException) error).problems();
                    assertThat(problems).extracting(WorkflowConditionProblem::relativePointer)
                            .containsExactly("/rules/0/ruleKey", "/rules/0/portKey", "/rules/0/priority",
                                    "/rules/2/ruleKey", "/rules/2/priority");
                    assertThat(problems.getFirst().ruleKey()).isNull();
                });
    }

    @Test
    void acceptsAllWhitelistedPriorityClassesAndBothSignedIntBoundariesWithoutCoercion() {
        for (Object priority : List.of((byte) -1, (short) -2, Integer.MIN_VALUE, Integer.MAX_VALUE,
                (long) Integer.MIN_VALUE, BigInteger.valueOf(Integer.MAX_VALUE))) {
            var decoded = codec.decodeNative(node(Map.of("condition", condition(List.of(rule("r", priority)))))).orElseThrow();
            assertThat(decoded.rules().getFirst().priority()).isEqualTo(((Number) priority).intValue());
        }
        for (Object priority : List.of(BigInteger.valueOf(Integer.MIN_VALUE).subtract(BigInteger.ONE),
                BigInteger.valueOf(Integer.MAX_VALUE).add(BigInteger.ONE))) {
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(List.of(rule("r", priority)))))))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
    }

    @Test
    void rejectsInvalidNativeKeysDefaultsAndPreservesInactiveMalformedBuilder() {
        for (String invalid : List.of("", " ", " padded", "padded ", "\uD800", "\uDC00")) {
            Map<String, Object> config = condition(List.of(rule("r", 1)));
            config.put("defaultPort", invalid);
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", config))))
                    .isInstanceOf(WorkflowConditionValidationException.class);
            WorkflowNodeTemplate invalidNode = new WorkflowNodeTemplate(invalid, "gate", WorkflowNodeType.CONDITION,
                    WorkflowOwnerType.PLATFORM, "", 0, true, Map.of(), Map.of(), Map.of("condition", condition(List.of())), Map.of());
            assertThatThrownBy(() -> codec.decodeNative(invalidNode)).isInstanceOf(WorkflowConditionValidationException.class);
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(List.of(rule(invalid, 1)))))))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
        Map<String, Object> author = rule("r", 1);
        author.put("builderDefinition", Map.of("unknown", "malformed but inactive"));
        assertThat(codec.decodeNative(node(Map.of("condition", condition(List.of(author))))).orElseThrow().rules().getFirst().builderDefinition())
                .isEmpty();
    }

    @Test
    void enforcesLimitsRequiredListsEnumsAndPriorityRange() {
        List<Map<String, Object>> rules = new ArrayList<>();
        for (int index = 0; index < 64; index++) {
            rules.add(rule("r" + index, index));
        }
        assertThat(codec.decodeNative(node(Map.of("condition", condition(rules))))).isPresent();
        rules.add(rule("last", 64));
        assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(rules)))))
                .isInstanceOf(WorkflowConditionValidationException.class);
        for (Object priority : List.of("1", 1D, 1F, BigDecimal.ONE, Long.MAX_VALUE, new OddNumber())) {
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(List.of(rule("r", priority)))))))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(Map.of("schemaVersion", 1, "mode", "EXCLUSIVE"),
                Map.of("schemaVersion", 1, "mode", "exclusive", "rules", List.of()),
                Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "rules", "bad"))) {
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", invalid))))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
    }

    @Test
    void rejectsMissingNullAndInvalidAuthoringModesAtTheKnownRuleField() {
        List<Map<String, Object>> invalidRules = new ArrayList<>();
        Map<String, Object> missing = rule("r", 1);
        missing.remove("authoringMode");
        invalidRules.add(missing);
        List<Object> invalidModes = new ArrayList<>(List.of("", "expression", "EXPRESSION ", "UNKNOWN", 1, true));
        invalidModes.add(null);
        for (Object mode : invalidModes) {
            Map<String, Object> invalid = rule("r", 1);
            invalid.put("authoringMode", mode);
            invalidRules.add(invalid);
        }
        for (Map<String, Object> invalid : invalidRules) {
            assertThatThrownBy(() -> codec.decodeNative(node(Map.of("condition", condition(List.of(invalid))))))
                    .isInstanceOf(WorkflowConditionValidationException.class)
                    .satisfies(error -> assertThat(((WorkflowConditionValidationException) error).problems())
                            .containsExactly(new WorkflowConditionProblem(WorkflowConditionProblem.Code.WORKFLOW_CONDITION_CONFIG_INVALID,
                                    WorkflowConditionProblem.Field.AUTHORING_MODE, "r", "/rules/0/authoringMode", null, null)));
        }
    }

    static WorkflowNodeTemplate node(Map<String, Object> config) {
        return new WorkflowNodeTemplate("gate", "gate", WorkflowNodeType.CONDITION, WorkflowOwnerType.PLATFORM,
                "", 1, true, Map.of(), Map.of(), config, Map.of());
    }

    static Map<String, Object> condition(List<? extends Map<String, Object>> rules) {
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "rules", rules));
    }

    static Map<String, Object> rule(String key, Object priority) {
        return new LinkedHashMap<>(Map.of("ruleKey", key, "portKey", "yes", "priority", priority,
                "authoringMode", "EXPRESSION", "expression", Map.of("providerCode", "OTHER",
                        "providerContractVersion", "2", "dialectVersion", "D", "source", "input.ok == true")));
    }

    static final class OddNumber extends Number {
        @Override public int intValue() { throw new AssertionError("must not invoke"); }
        @Override public long longValue() { throw new AssertionError("must not invoke"); }
        @Override public float floatValue() { throw new AssertionError("must not invoke"); }
        @Override public double doubleValue() { throw new AssertionError("must not invoke"); }
        @Override public String toString() { throw new AssertionError("must not invoke"); }
    }
}
