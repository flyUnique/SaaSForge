package io.saasforge.workflow.core.condition;

import java.util.Objects;
import java.util.Set;

public record WorkflowConditionProblem(
        Code code, Field field, String ruleKey, String relativePointer, Integer line, Integer column
) {
    public WorkflowConditionProblem {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(field, "field");
        if (!code.fields.contains(field.wireLabel())) {
            throw new IllegalArgumentException("Incompatible condition problem field");
        }
        if (ruleKey != null) {
            WorkflowConditionValues.key(ruleKey);
        }
        Objects.requireNonNull(relativePointer, "relativePointer");
        if (!relativePointer.isEmpty()) {
            if (!relativePointer.startsWith("/")) {
                throw new IllegalArgumentException("Invalid condition problem pointer");
            }
            for (String segment : relativePointer.substring(1).split("/", -1)) {
                if (!SEGMENTS.contains(segment) && !segment.matches("0|[1-9][0-9]*")) {
                    throw new IllegalArgumentException("Invalid condition problem pointer");
                }
            }
        }
        if ((line == null) != (column == null) || line != null && (line <= 0 || column <= 0)) {
            throw new IllegalArgumentException("Invalid condition problem coordinates");
        }
    }

    private static final Set<String> SEGMENTS = Set.of(
            "condition", "schemaVersion", "mode", "rules", "ruleKey", "portKey", "priority", "authoringMode", "defaultPort", "expression", "provider", "source", "builderDefinition", "field", "operator", "value", "valueRef", "combinator", "conditions");

    public enum Field {
        CONDITION("condition"),
        SCHEMA_VERSION("schemaVersion"),
        MODE("mode"),
        RULES("rules"),
        RULE_KEY("ruleKey"),
        PORT_KEY("portKey"),
        PRIORITY("priority"),
        AUTHORING_MODE("authoringMode"),
        DEFAULT_PORT("defaultPort"),
        EXPRESSION("expression"),
        PROVIDER("provider"),
        SOURCE("source"),
        BUILDER_DEFINITION("builderDefinition"),
        FIELD("field"),
        OPERATOR("operator"),
        VALUE("value"),
        VALUE_REF("valueRef"),
        COMBINATOR("combinator"),
        CONDITIONS("conditions");

        private final String wireLabel;

        Field(String wireLabel) {
            this.wireLabel = wireLabel;
        }

        public String wireLabel() {
            return wireLabel;
        }
    }

    public enum Code {
        WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED("Workflow condition schema is unsupported", "schemaVersion"),
        WORKFLOW_CONDITION_CONFIG_INVALID("Workflow condition configuration is invalid", "condition mode rules ruleKey portKey priority authoringMode defaultPort expression provider source builderDefinition"),
        WORKFLOW_CONDITION_RULE_LIMIT_EXCEEDED("Workflow condition rule limit is exceeded", "rules"),
        WORKFLOW_CONDITION_RULE_KEY_DUPLICATE("Workflow condition rule key is duplicated", "ruleKey"),
        WORKFLOW_CONDITION_PRIORITY_DUPLICATE("Workflow condition priority is duplicated", "priority"),
        WORKFLOW_CONDITION_PORT_INVALID("Workflow condition port is unavailable", "portKey defaultPort"),
        WORKFLOW_CONDITION_PORT_LIMIT_EXCEEDED("Workflow condition port limit is exceeded", "rules"),
        WORKFLOW_CONDITION_BUILDER_INVALID("Workflow condition builder is invalid", "builderDefinition field operator value valueRef combinator conditions"),
        WORKFLOW_CONDITION_LITERAL_UNSUPPORTED("Workflow condition literal is unsupported", "value"),
        WORKFLOW_EXPRESSION_PROFILE_UNSUPPORTED("Workflow expression profile is unsupported", "provider"),
        WORKFLOW_EXPRESSION_PROVIDER_UNAVAILABLE("Workflow expression provider is unavailable", "source builderDefinition provider"),
        WORKFLOW_EXPRESSION_SCHEMA_UNSUPPORTED("Workflow expression schema is unsupported", "source builderDefinition"),
        WORKFLOW_EXPRESSION_SYNTAX_INVALID("Workflow expression syntax is invalid", "source builderDefinition"),
        WORKFLOW_EXPRESSION_OPERATOR_UNSUPPORTED("Workflow expression operator is unsupported", "source builderDefinition operator"),
        WORKFLOW_EXPRESSION_REFERENCE_INVALID("Workflow expression reference is unavailable", "source builderDefinition field valueRef"),
        WORKFLOW_EXPRESSION_FUNCTION_FORBIDDEN("Workflow expression function is forbidden", "source builderDefinition"),
        WORKFLOW_EXPRESSION_TYPE_MISMATCH("Workflow expression types are incompatible", "source builderDefinition field value valueRef"),
        WORKFLOW_EXPRESSION_COMPLEXITY_EXCEEDED("Workflow expression complexity limit is exceeded", "source builderDefinition"),
        WORKFLOW_EXPRESSION_POLICY_REJECTED("Workflow expression policy is rejected", "source builderDefinition"),
        WORKFLOW_EXPRESSION_CONTEXT_INVALID("Workflow expression context is invalid", "source builderDefinition"),
        WORKFLOW_EXPRESSION_INPUT_LIMIT_EXCEEDED("Workflow expression input limit is exceeded", "source builderDefinition"),
        WORKFLOW_EXPRESSION_EVALUATION_LIMIT_EXCEEDED("Workflow expression evaluation limit is exceeded", "source builderDefinition"),
        WORKFLOW_EXPRESSION_EVALUATION_TIMEOUT("Workflow expression evaluation timed out", "source builderDefinition"),
        WORKFLOW_EXPRESSION_RESULT_INVALID("Workflow expression result is invalid", "source builderDefinition"),
        WORKFLOW_EXPRESSION_PLAN_DIGEST_MISMATCH("Workflow expression plan digest is invalid", "source builderDefinition"),
        WORKFLOW_EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED("Workflow expression validation compilation is unsupported", "source builderDefinition"),
        WORKFLOW_EXPRESSION_INTERNAL_ERROR("Workflow expression compilation failed", "source builderDefinition provider");

        private final String safeMessage;
        private final Set<String> fields;

        Code(String safeMessage, String fields) {
            this.safeMessage = safeMessage;
            this.fields = Set.of(fields.split(" "));
        }

        public String wireCode() {
            return name();
        }

        public String safeMessage() {
            return safeMessage;
        }
    }
}
