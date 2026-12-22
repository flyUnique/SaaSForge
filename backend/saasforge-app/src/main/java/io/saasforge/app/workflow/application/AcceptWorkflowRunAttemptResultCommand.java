package io.saasforge.app.workflow.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;

import java.util.Objects;

public record AcceptWorkflowRunAttemptResultCommand(
        SecurityContext context,
        Long runId,
        Long attemptId,
        WorkflowNodeExecutionResult result
) {

    public AcceptWorkflowRunAttemptResultCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(result, "result must not be null");
    }
}
