package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;

public record DispatchWorkflowRunCommand(
        SecurityContext context,
        Long runId,
        String idempotencyKey
) {
}
