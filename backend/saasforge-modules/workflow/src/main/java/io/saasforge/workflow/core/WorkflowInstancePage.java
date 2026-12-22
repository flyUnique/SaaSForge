package io.saasforge.workflow.core;

import java.util.List;
import java.util.Objects;

public record WorkflowInstancePage(
        List<WorkflowInstance> items,
        long total
) {

    public WorkflowInstancePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
