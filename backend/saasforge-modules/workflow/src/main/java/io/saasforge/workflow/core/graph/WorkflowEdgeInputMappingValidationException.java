package io.saasforge.workflow.core.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class WorkflowEdgeInputMappingValidationException extends RuntimeException {

    private static final Map<String, Rule> RULES = Map.of(
            "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", new Rule("Input mapping entry is invalid", Set.of("inputMapping")),
            "WORKFLOW_INPUT_MAPPING_PATH_INVALID", new Rule("Input mapping path is invalid", Set.of("targetPath", "source")),
            "WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP", new Rule("Input mapping target paths overlap", Set.of("targetPath")),
            "WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN", new Rule("Input mapping source path is unavailable", Set.of("source")),
            "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN", new Rule("Input mapping target path is unavailable", Set.of("targetPath")),
            "WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE", new Rule("Input mapping source is not exposable", Set.of("source")),
            "WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE", new Rule("Input mapping target is not writable", Set.of("targetPath")),
            "WORKFLOW_INPUT_MAPPING_TYPE_INCOMPATIBLE", new Rule("Input mapping types are incompatible", Set.of("source")),
            "WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE", new Rule("Input mapping nullability is incompatible", Set.of("required")),
            "WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING", new Rule("Required input mapping target is missing", Set.of("required"))
    );

    private final List<Problem> problems;

    public WorkflowEdgeInputMappingValidationException(List<Problem> problems) {
        super("Workflow input mapping is invalid", null, false, false);
        Objects.requireNonNull(problems, "problems must not be null");
        Map<Key, Problem> unique = new LinkedHashMap<>();
        for (Problem problem : problems) {
            Problem required = Objects.requireNonNull(problem, "problems must not contain null");
            unique.putIfAbsent(new Key(required.code(), required.field(), required.validTargetPath()), required);
        }
        List<Problem> ordered = new ArrayList<>(unique.values());
        ordered.sort(Comparator.comparing(Problem::validTargetPath, Comparator.nullsFirst(String::compareTo))
                .thenComparing(Problem::code).thenComparing(Problem::field).thenComparing(Problem::message));
        this.problems = List.copyOf(ordered);
    }

    public List<Problem> problems() {
        return problems;
    }

    public record Problem(String code, String message, String field, String validTargetPath) {

        public Problem {
            Rule rule = RULES.get(code);
            if (rule == null || !rule.message().equals(message) || !rule.fields().contains(field)) {
                throw new IllegalArgumentException("problem must use a stable mapping diagnostic");
            }
            if (validTargetPath != null) {
                WorkflowDataPathSupport.parseRelative(validTargetPath, "validTargetPath");
            }
        }
    }

    private record Rule(String message, Set<String> fields) {
    }

    private record Key(String code, String field, String validTargetPath) {
    }
}
