package io.saasforge.workflow.core.condition;

import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowConditionBuilderCompilerTest {
    private final WorkflowConditionBuilderCompiler compiler = new WorkflowConditionBuilderCompiler();
    static final ExpressionContextSchema SCHEMA = new ExpressionContextSchema("test", List.of(
            field("input.n", ExpressionValueType.NUMBER, null, false, true),
            field("input.other", ExpressionValueType.NUMBER, null, false, true),
            field("input.optional", ExpressionValueType.NUMBER, null, false, false),
            field("input.nullable", ExpressionValueType.NUMBER, null, true, true),
            field("input.s", ExpressionValueType.STRING, null, false, true),
            field("input.b", ExpressionValueType.BOOLEAN, null, false, true),
            field("input.list", ExpressionValueType.LIST, ExpressionValueType.NUMBER, false, true)));
    static final ExpressionAuthoringProfile PROFILE = new ExpressionAuthoringProfile(new ExpressionPolicy(
            "OTHER_PROFILE", ExpressionTrustLevel.UNTRUSTED_AUTHOR, Set.of("input", "workflow", "evaluation"),
            Set.of("contains", "include", "exists"), ExpressionHardLimits.defaults()), Set.of(
            "EQUALS", "NOT_EQUALS", "GREATER_THAN", "GREATER_THAN_OR_EQUALS", "LESS_THAN", "LESS_THAN_OR_EQUALS",
            "IS_NULL", "IS_NOT_NULL", "EXISTS", "NOT_EXISTS", "CONTAINS", "IN", "NOT_IN"),
            ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS);

    @Test
    void emitsEveryOperatorWithDeterministicExplicitParentheses() {
        Map<String, String> comparisons = Map.of("EQUALS", "==", "NOT_EQUALS", "!=", "GREATER_THAN", ">",
                "GREATER_THAN_OR_EQUALS", ">=", "LESS_THAN", "<", "LESS_THAN_OR_EQUALS", "<=");
        comparisons.forEach((operator, token) -> assertThat(compile(leaf("input.n", operator, "value", -1)))
                .isEqualTo("(input.n " + token + " -1)"));
        assertThat(compile(leaf("input.n", "EQUALS", "valueRef", "input.other"))).isEqualTo("(input.n == input.other)");
        assertThat(compile(leaf("input.s", "CONTAINS", "value", "abc"))).isEqualTo("contains(input.s, 'abc')");
        assertThat(compile(leaf("input.n", "IN", "valueRef", "input.list"))).isEqualTo("include(input.list, input.n)");
        assertThat(compile(leaf("input.n", "NOT_IN", "valueRef", "input.list"))).isEqualTo("(!include(input.list, input.n))");
        assertThat(compile(Map.of("field", "input.n", "operator", "EXISTS"))).isEqualTo("exists(input.n)");
        assertThat(compile(Map.of("field", "input.n", "operator", "NOT_EXISTS"))).isEqualTo("(!exists(input.n))");
        assertThat(compile(Map.of("field", "input.optional", "operator", "IS_NULL"))).isEqualTo("(input.optional == nil)");
        assertThat(compile(Map.of("field", "input.nullable", "operator", "IS_NOT_NULL"))).isEqualTo("(input.nullable != nil)");
        assertThat(compile(leaf("input.optional", "EQUALS", "value", null))).isEqualTo("(input.optional == nil)");
        assertThat(compile(group("AND", List.of(leaf("input.b", "EQUALS", "value", true),
                group("OR", List.of(leaf("input.n", "LESS_THAN", "value", 2)))))))
                .isEqualTo("((input.b == true) && ((input.n < 2)))");
    }

    @Test
    void rejectsInvalidGrammarArityUnknownFieldsAndCyclesAtKnownParent() {
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(
                group("AND", List.of()), group("NOT", List.of()), group("NOT", List.of(Map.of(), Map.of())),
                Map.of("field", "input.n", "operator", "EXISTS", "value", 1),
                Map.of("field", "input.n", "operator", "EQUALS"),
                Map.of("field", "input.n", "operator", "EQUALS", "value", 1, "valueRef", "input.other"),
                Map.of("field", "input.n", "operator", "EXISTS", "SECRET", true))) {
            assertThatThrownBy(() -> compile(invalid)).isInstanceOf(WorkflowConditionValidationException.class);
        }
        Map<String, Object> cyclic = new LinkedHashMap<>();
        cyclic.put("combinator", "NOT");
        cyclic.put("conditions", List.of(cyclic));
        assertThatThrownBy(() -> compile(cyclic)).isInstanceOf(WorkflowConditionValidationException.class);
        Map<String, Object> nested = Map.of("field", "input.n", "operator", "EXISTS");
        for (int index = 0; index < 15; index++) {
            nested = group("NOT", List.of(nested));
        }
        assertThat(compile(nested)).isNotBlank();
        Map<String, Object> tooDeep = group("NOT", List.of(nested));
        assertThatThrownBy(() -> compile(tooDeep)).isInstanceOf(WorkflowConditionValidationException.class);
    }

    @Test
    void enforcesSchemaReferencesOperatorProfileAndStaticNullTypes() {
        for (String path : List.of("input.missing", "variables.secret", "input.n[0]", "input.*", "input.n()")) {
            assertThatThrownBy(() -> compile(Map.of("field", path, "operator", "EXISTS")))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
        for (Map<String, Object> invalid : List.of(
                leaf("input.n", "EQUALS", "value", null), leaf("input.optional", "EQUALS", "value", 1),
                leaf("input.nullable", "GREATER_THAN", "value", 0), leaf("input.b", "LESS_THAN", "value", false),
                leaf("input.n", "CONTAINS", "value", "a"), leaf("input.s", "IN", "valueRef", "input.list"),
                leaf("input.n", "IN", "value", List.of(1)), leaf("input.n", "EQUALS", "valueRef", "input.optional"))) {
            assertThatThrownBy(() -> compile(invalid)).isInstanceOf(WorkflowConditionValidationException.class);
        }
        ExpressionAuthoringProfile limited = new ExpressionAuthoringProfile(PROFILE.policy(), Set.of("EXISTS"), PROFILE.executionMode());
        assertThatThrownBy(() -> compiler.compileBuilder(leaf("input.n", "EQUALS", "value", 1), SCHEMA, limited))
                .isInstanceOf(WorkflowConditionValidationException.class);
    }

    @Test
    void emitsExactNumbersAndRejectsHugeExpansionBeforeAllocation() {
        for (Object number : List.of(new BigDecimal("-12.3400"), -12.34D, -12.34F)) {
            assertThat(compile(leaf("input.n", "EQUALS", "value", number))).isEqualTo("(input.n == -12.34)");
        }
        assertThat(compile(leaf("input.n", "EQUALS", "value", new BigDecimal("1E+3")))).isEqualTo("(input.n == 1000)");
        assertThat(compile(leaf("input.n", "EQUALS", "value", new BigDecimal("-0.000")))).isEqualTo("(input.n == 0)");
        assertThat(compile(leaf("input.n", "EQUALS", "value", new BigInteger("9007199254740993"))))
                .isEqualTo("(input.n == 9007199254740993)");
        for (Object invalid : List.of(new BigDecimal("1E+2147483647"), new BigDecimal("1E-2147483647"),
                new WorkflowConditionConfigCodecTest.OddNumber(), Double.NaN, Float.POSITIVE_INFINITY)) {
            assertThatThrownBy(() -> compile(leaf("input.n", "EQUALS", "value", invalid)))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
    }

    @Test
    void remainsDeterministicAcrossMapOrderLocaleAndUnknownGroupKeys() {
        Map<String, Object> original = leaf("input.n", "EQUALS", "value", new BigDecimal("-1.2300"));
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("value", new BigDecimal("-1.2300"));
        reversed.put("operator", "EQUALS");
        reversed.put("field", "input.n");
        java.util.Locale previous = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            assertThat(compile(original)).isEqualTo("(input.n == -1.23)");
            assertThat(compile(reversed)).isEqualTo("(input.n == -1.23)");
        } finally { java.util.Locale.setDefault(previous); }
        Map<String, Object> unknown = new LinkedHashMap<>(group("AND", List.of(original)));
        unknown.put("SECRET raw key", true);
        assertThatThrownBy(() -> compile(unknown)).satisfies(error -> {
            var problem = ((WorkflowConditionValidationException) error).problems().getFirst();
            assertThat(problem.relativePointer()).isEqualTo("/builderDefinition");
            assertThat(problem.toString()).doesNotContain("SECRET");
        });
    }

    @Test
    void missingActiveFieldIsStructural() {
        assertThatThrownBy(() -> compile(Map.of("operator", "EXISTS")))
                .satisfies(error -> assertThat(((WorkflowConditionValidationException) error).problems().getFirst().code().wireCode())
                        .isEqualTo("WORKFLOW_CONDITION_BUILDER_INVALID"));
    }

    @Test
    void nullableListsKeepCoreNullEqualitySemantics() {
        ExpressionContextSchema schema = new ExpressionContextSchema("test", List.of(field("input.list",
                ExpressionValueType.LIST, ExpressionValueType.NUMBER, true, true)));
        assertThat(compiler.compileBuilder(leaf("input.list", "EQUALS", "value", null), schema, PROFILE))
                .isEqualTo("(input.list == nil)");
    }

    @Test
    void escapesRestrictedStringsAndHonorsSourceAndStringBudgets() {
        assertThat(compile(leaf("input.s", "EQUALS", "value", "a'\\\n\r\t")))
                .isEqualTo("(input.s == 'a\\'\\\\\\n\\r\\t')");
        for (Object invalid : List.of("${secret}", "\u0000", "\b", "\uD800", "\uDC00", new Object())) {
            assertThatThrownBy(() -> compile(leaf("input.s", "EQUALS", "value", invalid)))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
        ExpressionHardLimits small = new ExpressionHardLimits(30, 512, 512, 32, 65536, 16, 512, 4, 1000,
                Duration.ofMillis(50), Duration.ofMillis(100), Duration.ofMillis(200));
        ExpressionAuthoringProfile limited = new ExpressionAuthoringProfile(new ExpressionPolicy("P",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR, Set.of("input"), Set.of(), small), PROFILE.supportedOperators(), PROFILE.executionMode());
        assertThatThrownBy(() -> compiler.compileBuilder(leaf("input.s", "EQUALS", "value", "中文"), SCHEMA, limited))
                .isInstanceOf(WorkflowConditionValidationException.class);
        assertThatThrownBy(() -> compiler.compileBuilder(leaf("input.n", "EQUALS", "value", new BigDecimal("1e30")), SCHEMA, limited))
                .isInstanceOf(WorkflowConditionValidationException.class);
    }

    private String compile(Map<String, Object> ast) { return compiler.compileBuilder(ast, SCHEMA, PROFILE); }
    static Map<String, Object> leaf(String field, String operator, String operand, Object value) {
        Map<String, Object> ast = new LinkedHashMap<>(Map.of("field", field, "operator", operator));
        ast.put(operand, value);
        return ast;
    }
    static Map<String, Object> group(String combinator, List<?> children) { return Map.of("combinator", combinator, "conditions", children); }
    private static ExpressionSchemaField field(String path, ExpressionValueType type, ExpressionValueType element, boolean nullable, boolean required) {
        return new ExpressionSchemaField(path, type, element, nullable, required, "NORMAL");
    }
}
