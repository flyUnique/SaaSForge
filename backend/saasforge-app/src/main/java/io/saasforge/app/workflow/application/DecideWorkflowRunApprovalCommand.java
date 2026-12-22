package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record DecideWorkflowRunApprovalCommand(
        SecurityContext context,
        Long runId,
        Long nodeRunId,
        Map<String, Object> outputRefs,
        List<String> selectedPorts,
        String idempotencyKey
) {

    public DecideWorkflowRunApprovalCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        outputRefs = Map.copyOf(Objects.requireNonNullElse(outputRefs, Map.of()));
        selectedPorts = List.copyOf(Objects.requireNonNullElse(selectedPorts, List.of()));
        if (selectedPorts.isEmpty()) {
            throw new IllegalArgumentException("selectedPorts must not be empty");
        }
        selectedPorts.forEach(port -> requireText(port, "selectedPort"));
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
