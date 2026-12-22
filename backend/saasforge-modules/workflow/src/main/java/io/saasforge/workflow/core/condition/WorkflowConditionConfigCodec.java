package io.saasforge.workflow.core.condition;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field;

/** Projects known active author facts without normalizing or modifying author payloads. */
public final class WorkflowConditionConfigCodec {
    public Optional<WorkflowConditionDefinition> decodeNative(WorkflowNodeTemplate node) {
        Inspection inspection = inspectNative(node);
        if (!inspection.problems().isEmpty()) {
            throw new WorkflowConditionValidationException(inspection.problems());
        }
        return Optional.ofNullable(inspection.definition());
    }

    public static boolean hasSchemaVersion(WorkflowNodeTemplate node) {
        return (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP)
                && node.config().get("condition") instanceof Map<?, ?> condition && condition.containsKey("schemaVersion");
    }

    /** Retains independently usable rules for aggregate validation without changing strict decode. */
    public Inspection inspectNative(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node");
        if (!hasSchemaVersion(node)) {
            return new Inspection(false, null, List.of());
        }
        Map<?, ?> condition = (Map<?, ?>) node.config().get("condition");
        List<WorkflowConditionProblem> problems = new ArrayList<>();
        if (node.config().containsKey("conditionKey") || node.config().containsKey("condition_key")) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.CONDITION, null, ""));
        }
        try {
            if (WorkflowConditionValues.integer(condition.get("schemaVersion")) != 1) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException ignored) {
            return new Inspection(true, null, List.of(problem(Code.WORKFLOW_CONDITION_SCHEMA_UNSUPPORTED,
                    Field.SCHEMA_VERSION, null, "/schemaVersion")));
        }
        try {
            WorkflowConditionValues.key(node.nodeKey());
        } catch (IllegalArgumentException ignored) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.CONDITION, null, ""));
        }
        WorkflowConditionMode mode = null;
        try {
            mode = WorkflowConditionMode.valueOf((String) condition.get("mode"));
        } catch (RuntimeException ignored) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.MODE, null, "/mode"));
        }
        String defaultPort = null;
        if (condition.get("defaultPort") != null) {
            defaultPort = key(condition.get("defaultPort"), Field.DEFAULT_PORT, null, "/defaultPort", problems);
        }
        boolean usableParent = problems.isEmpty();
        List<WorkflowConditionRule> rules = new ArrayList<>();
        if (!(condition.get("rules") instanceof List<?> authors)) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.RULES, null, "/rules"));
            usableParent = false;
        } else if (authors.size() > 64) {
            problems.add(problem(Code.WORKFLOW_CONDITION_RULE_LIMIT_EXCEEDED, Field.RULES, null, "/rules"));
            usableParent = false;
        } else {
            Set<String> keys = new HashSet<>();
            Set<Integer> priorities = new HashSet<>();
            for (int index = 0; index < authors.size(); index++) {
                decodeRule(authors.get(index), index, keys, priorities, rules, problems);
            }
        }
        rules.sort(Comparator.comparingInt(WorkflowConditionRule::priority).thenComparing(WorkflowConditionRule::ruleKey));
        return new Inspection(true, usableParent ? new WorkflowConditionDefinition(mode, defaultPort, rules) : null, problems);
    }

    public record Inspection(boolean nativeCondition, WorkflowConditionDefinition definition, List<WorkflowConditionProblem> problems) {
        public Inspection { problems = List.copyOf(problems); }
    }

    private void decodeRule(Object raw, int index, Set<String> keys, Set<Integer> priorities,
            List<WorkflowConditionRule> rules, List<WorkflowConditionProblem> problems) {
        String pointer = "/rules/" + index;
        if (!(raw instanceof Map<?, ?> rule)) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.RULES, null, pointer));
            return;
        }
        int before = problems.size();
        String ruleKey = key(rule.get("ruleKey"), Field.RULE_KEY, null, pointer + "/ruleKey", problems);
        if (ruleKey != null && !keys.add(ruleKey)) {
            problems.add(problem(Code.WORKFLOW_CONDITION_RULE_KEY_DUPLICATE, Field.RULE_KEY, ruleKey, pointer + "/ruleKey"));
        }
        String portKey = key(rule.get("portKey"), Field.PORT_KEY, ruleKey, pointer + "/portKey", problems);
        int priority = 0;
        try {
            priority = WorkflowConditionValues.integer32(rule.get("priority"));
            if (!priorities.add(priority)) {
                problems.add(problem(Code.WORKFLOW_CONDITION_PRIORITY_DUPLICATE, Field.PRIORITY, ruleKey, pointer + "/priority"));
            }
        } catch (RuntimeException ignored) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.PRIORITY, ruleKey, pointer + "/priority"));
        }
        WorkflowConditionAuthoringMode mode = null;
        try {
            mode = WorkflowConditionAuthoringMode.valueOf((String) rule.get("authoringMode"));
        } catch (RuntimeException ignored) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.AUTHORING_MODE, ruleKey, pointer + "/authoringMode"));
        }
        String provider = null;
        String contract = null;
        String dialect = null;
        String source = null;
        if (!(rule.get("expression") instanceof Map<?, ?> expression)) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.EXPRESSION, ruleKey, pointer + "/expression"));
        } else {
            provider = key(expression.get("providerCode"), Field.PROVIDER, ruleKey, pointer + "/expression", problems);
            contract = key(expression.get("providerContractVersion"), Field.PROVIDER, ruleKey, pointer + "/expression", problems);
            dialect = key(expression.get("dialectVersion"), Field.PROVIDER, ruleKey, pointer + "/expression", problems);
            if (mode == WorkflowConditionAuthoringMode.EXPRESSION) {
                if (expression.get("source") instanceof String text && !text.isBlank()) {
                    source = text;
                } else {
                    problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.SOURCE, ruleKey, pointer + "/expression/source"));
                }
            }
        }
        Map<String, Object> builder = Map.of();
        if (mode == WorkflowConditionAuthoringMode.BUILDER) {
            if (rule.get("builderDefinition") instanceof Map<?, ?> value) {
                Map<String, Object> copied = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : value.entrySet()) {
                    if (!(entry.getKey() instanceof String name)) {
                        problems.add(problem(Code.WORKFLOW_CONDITION_BUILDER_INVALID, Field.BUILDER_DEFINITION,
                                ruleKey, pointer + "/builderDefinition"));
                        break;
                    }
                    copied.put(name, entry.getValue());
                }
                builder = Collections.unmodifiableMap(copied);
            } else {
                problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.BUILDER_DEFINITION, ruleKey, pointer + "/builderDefinition"));
            }
        }
        if (problems.size() == before) {
            rules.add(new WorkflowConditionRule(ruleKey, portKey, priority, index, mode,
                    provider, contract, dialect, source, builder));
        }
    }

    private String key(Object raw, Field field, String ruleKey, String pointer, List<WorkflowConditionProblem> problems) {
        try {
            return WorkflowConditionValues.key(raw);
        } catch (IllegalArgumentException ignored) {
            problems.add(problem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, field, ruleKey, pointer));
            return null;
        }
    }

    private WorkflowConditionProblem problem(Code code, Field field, String ruleKey, String pointer) {
        return new WorkflowConditionProblem(code, field, ruleKey, pointer, null, null);
    }
}
