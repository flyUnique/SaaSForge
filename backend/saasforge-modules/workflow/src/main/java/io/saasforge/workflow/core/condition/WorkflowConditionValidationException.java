package io.saasforge.workflow.core.condition;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public final class WorkflowConditionValidationException extends RuntimeException {
    private final List<WorkflowConditionProblem> problems;

    public WorkflowConditionValidationException(List<WorkflowConditionProblem> problems) {
        super("Workflow condition is invalid", null, false, false);
        Objects.requireNonNull(problems, "problems");
        this.problems = List.copyOf(new LinkedHashSet<>(problems));
        if (this.problems.isEmpty()) {
            throw new IllegalArgumentException("Condition problems must not be empty");
        }
    }

    public List<WorkflowConditionProblem> problems() {
        return problems;
    }
}
