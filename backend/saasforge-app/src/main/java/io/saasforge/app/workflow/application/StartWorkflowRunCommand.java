package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record StartWorkflowRunCommand(
        SecurityContext context,
        String flowCode,
        Map<String, Object> inputRefs
) {

    public StartWorkflowRunCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (flowCode == null || flowCode.isBlank()) {
            throw new IllegalArgumentException("flowCode must not be blank");
        }
        inputRefs = Map.copyOf(Objects.requireNonNullElse(inputRefs, Map.of()));
    }
}
