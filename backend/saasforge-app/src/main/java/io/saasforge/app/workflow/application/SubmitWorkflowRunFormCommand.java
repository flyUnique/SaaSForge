package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record SubmitWorkflowRunFormCommand(
        SecurityContext context,
        Long runId,
        Long nodeRunId,
        Map<String, Object> data,
        List<String> selectedPorts,
        Integer expectedVersionNo
) {

    public SubmitWorkflowRunFormCommand {
        if (expectedVersionNo == null || expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must be explicitly provided and non-negative");
        }
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        data = Map.copyOf(Objects.requireNonNullElse(data, Map.of()));
        selectedPorts = List.copyOf(Objects.requireNonNullElse(selectedPorts, List.of("ok")));
    }
}
