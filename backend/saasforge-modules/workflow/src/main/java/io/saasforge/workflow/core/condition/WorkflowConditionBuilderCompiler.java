package io.saasforge.workflow.core.condition;

import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field;

/** Bounded author AST projection; the selected expression provider remains the final grammar gate. */
public final class WorkflowConditionBuilderCompiler {
    public String compileBuilder(Map<String, Object> builderDefinition, ExpressionContextSchema schema,
            ExpressionAuthoringProfile profile) {
        return compileBuilder(builderDefinition, schema, profile, null, "/builderDefinition");
    }

    String compileBuilder(Map<String, Object> builderDefinition, ExpressionContextSchema schema,
            ExpressionAuthoringProfile profile, String ruleKey, String pointer) {
        return new Emission(schema, profile, ruleKey).compile(builderDefinition, pointer);
    }

    private static final class Emission {
        private final Map<String, ExpressionSchemaField> fields = new HashMap<>();
        private final ExpressionAuthoringProfile profile;
        private final String ruleKey;
        private final StringBuilder source = new StringBuilder();
        private final IdentityHashMap<Object, Boolean> active = new IdentityHashMap<>();
        private int nodes;
        private int bytes;

        private Emission(ExpressionContextSchema schema, ExpressionAuthoringProfile profile, String ruleKey) {
            Objects.requireNonNull(schema, "schema").fields().forEach(field -> fields.put(field.path(), field));
            this.profile = Objects.requireNonNull(profile, "profile");
            this.ruleKey = ruleKey;
        }

        private String compile(Map<String, Object> ast, String pointer) {
            emit(ast, pointer, 1);
            return source.toString();
        }

        private void emit(Object raw, String pointer, int depth) {
            if (++nodes > profile.policy().hardLimits().astNodes()
                    || depth > Math.min(16, profile.policy().hardLimits().astDepth())) {
                throw error(Code.WORKFLOW_EXPRESSION_COMPLEXITY_EXCEEDED, Field.BUILDER_DEFINITION, pointer);
            }
            if (!(raw instanceof Map<?, ?> ast) || active.put(raw, true) != null) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.BUILDER_DEFINITION, pointer);
            }
            try {
                if (ast.containsKey("combinator") || ast.containsKey("conditions")) {
                    group(ast, pointer, depth);
                } else {
                    leaf(ast, pointer);
                }
            } finally {
                active.remove(raw);
            }
        }

        private void group(Map<?, ?> ast, String pointer, int depth) {
            if (!ast.keySet().equals(Set.of("combinator", "conditions"))) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.BUILDER_DEFINITION, pointer);
            }
            if (!(ast.get("combinator") instanceof String combinator)
                    || !Set.of("AND", "OR", "NOT").contains(combinator)) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.COMBINATOR, pointer + "/combinator");
            }
            if (!(ast.get("conditions") instanceof List<?> children) || children.isEmpty()
                    || combinator.equals("NOT") && children.size() != 1) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.CONDITIONS, pointer + "/conditions");
            }
            if (children.size() > profile.policy().hardLimits().astNodes()) {
                throw error(Code.WORKFLOW_EXPRESSION_COMPLEXITY_EXCEEDED, Field.BUILDER_DEFINITION, pointer);
            }
            append(combinator.equals("NOT") ? "(!" : "(", pointer);
            for (int index = 0; index < children.size(); index++) {
                if (index > 0) {
                    append(combinator.equals("AND") ? " && " : " || ", pointer);
                }
                emit(children.get(index), pointer + "/conditions/" + index, depth + 1);
            }
            append(")", pointer);
        }

        private void leaf(Map<?, ?> ast, String pointer) {
            if (!Set.of("field", "operator", "value", "valueRef").containsAll(ast.keySet())) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.BUILDER_DEFINITION, pointer);
            }
            if (!ast.containsKey("field")) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.FIELD, pointer + "/field");
            }
            ExpressionSchemaField left = reference(ast.get("field"), Field.FIELD, pointer + "/field");
            if (!(ast.get("operator") instanceof String operator)) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.OPERATOR, pointer + "/operator");
            }
            if (!profile.supportedOperators().contains(operator)) {
                throw error(Code.WORKFLOW_EXPRESSION_OPERATOR_UNSUPPORTED, Field.OPERATOR, pointer + "/operator");
            }
            boolean hasValue = ast.containsKey("value");
            boolean hasRef = ast.containsKey("valueRef");
            boolean unary = Set.of("EXISTS", "NOT_EXISTS", "IS_NULL", "IS_NOT_NULL").contains(operator);
            if (unary ? hasValue || hasRef : hasValue == hasRef) {
                throw error(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.BUILDER_DEFINITION, pointer);
            }
            if (unary) {
                if (operator.equals("EXISTS") || operator.equals("NOT_EXISTS")) {
                    append((operator.equals("NOT_EXISTS") ? "(!" : "") + "exists(" + left.path() + ")"
                            + (operator.equals("NOT_EXISTS") ? ")" : ""), pointer);
                } else {
                    require(nullable(left), Field.FIELD, pointer + "/field");
                    append("(" + left.path() + (operator.equals("IS_NULL") ? " == nil)" : " != nil)"), pointer);
                }
                return;
            }
            ExpressionSchemaField right = hasRef ? reference(ast.get("valueRef"), Field.VALUE_REF, pointer + "/valueRef") : null;
            Field operandField = hasRef ? Field.VALUE_REF : Field.VALUE;
            String operandPointer = pointer + (hasRef ? "/valueRef" : "/value");
            Object literal = ast.get("value");
            if (operator.equals("IN") || operator.equals("NOT_IN")) {
                require(right != null && right.type() == ExpressionValueType.LIST && !nullable(right)
                        && scalar(left.type()) && !nullable(left) && left.type() == right.elementType(), operandField, operandPointer);
                append((operator.equals("NOT_IN") ? "(!" : "") + "include(" + right.path() + ", " + left.path() + ")"
                        + (operator.equals("NOT_IN") ? ")" : ""), pointer);
                return;
            }
            String emitted;
            ExpressionValueType rightType;
            if (right == null) {
                emitted = WorkflowConditionLiteral.emit(literal, profile.policy().hardLimits(),
                        () -> error(Code.WORKFLOW_CONDITION_LITERAL_UNSUPPORTED, Field.VALUE, operandPointer));
                rightType = literal == null ? ExpressionValueType.NULL : literal instanceof String ? ExpressionValueType.STRING
                        : literal instanceof Boolean ? ExpressionValueType.BOOLEAN : ExpressionValueType.NUMBER;
            } else {
                emitted = right.path();
                rightType = right.type();
            }
            boolean equality = operator.equals("EQUALS") || operator.equals("NOT_EQUALS");
            if (rightType == ExpressionValueType.NULL) {
                require(equality && nullable(left), operandField, operandPointer);
            } else {
                require(scalar(left.type()) && left.type() == rightType && !nullable(left)
                        && (right == null || !nullable(right)), operandField, operandPointer);
            }
            if (operator.equals("CONTAINS")) {
                require(left.type() == ExpressionValueType.STRING, Field.FIELD, pointer + "/field");
                append("contains(" + left.path() + ", " + emitted + ")", pointer);
                return;
            }
            String symbol = switch (operator) {
                case "EQUALS" -> "==";
                case "NOT_EQUALS" -> "!=";
                case "GREATER_THAN" -> ">";
                case "GREATER_THAN_OR_EQUALS" -> ">=";
                case "LESS_THAN" -> "<";
                case "LESS_THAN_OR_EQUALS" -> "<=";
                default -> throw error(Code.WORKFLOW_EXPRESSION_OPERATOR_UNSUPPORTED, Field.OPERATOR, pointer + "/operator");
            };
            if (!equality) {
                require(left.type() == ExpressionValueType.NUMBER || left.type() == ExpressionValueType.STRING,
                        Field.FIELD, pointer + "/field");
            }
            append("(" + left.path() + " " + symbol + " " + emitted + ")", pointer);
        }

        private ExpressionSchemaField reference(Object raw, Field field, String pointer) {
            if (!(raw instanceof String path) || !path.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
                    || !profile.policy().allowedVariableRoots().contains(path.substring(0, path.indexOf('.')))
                    || !fields.containsKey(path)) {
                throw error(Code.WORKFLOW_EXPRESSION_REFERENCE_INVALID, field, pointer);
            }
            return fields.get(path);
        }

        private boolean nullable(ExpressionSchemaField field) { return field.nullable() || !field.required(); }
        private boolean scalar(ExpressionValueType type) {
            return type == ExpressionValueType.BOOLEAN || type == ExpressionValueType.NUMBER || type == ExpressionValueType.STRING;
        }
        private void require(boolean valid, Field field, String pointer) {
            if (!valid) {
                throw error(Code.WORKFLOW_EXPRESSION_TYPE_MISMATCH, field, pointer);
            }
        }
        private void append(String value, String pointer) {
            bytes += value.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > profile.policy().hardLimits().sourceBytes()) {
                throw error(Code.WORKFLOW_EXPRESSION_COMPLEXITY_EXCEEDED, Field.BUILDER_DEFINITION, pointer);
            }
            source.append(value);
        }
        private WorkflowConditionValidationException error(Code code, Field field, String pointer) {
            return new WorkflowConditionValidationException(List.of(new WorkflowConditionProblem(code, field, ruleKey, pointer, null, null)));
        }
    }
}
