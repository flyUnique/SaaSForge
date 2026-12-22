package io.saasforge.workflow.core.condition;

import java.util.List;
import java.util.Objects;

public record WorkflowConditionDefinition(WorkflowConditionMode mode, String defaultPort, List<WorkflowConditionRule> rules) {
    public WorkflowConditionDefinition {
        Objects.requireNonNull(mode, "mode");
        if (defaultPort != null) {
            WorkflowConditionValues.key(defaultPort);
        }
        rules = List.copyOf(rules);
    }
}
