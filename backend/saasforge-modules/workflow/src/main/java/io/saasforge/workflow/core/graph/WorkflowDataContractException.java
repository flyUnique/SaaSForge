package io.saasforge.workflow.core.graph;

import java.util.Objects;

/** Bounded mechanism failure; deliberately retains no author content, cause or stack. */
public final class WorkflowDataContractException extends RuntimeException {
    public enum Code {
        WORKFLOW_START_INPUT_CONTRACT_REQUIRED,
        WORKFLOW_START_INPUT_CONTRACT_INVALID,
        WORKFLOW_DATA_CONTRACT_LIMIT
    }

    private final Code code;

    public WorkflowDataContractException(Code code) {
        super(message(Objects.requireNonNull(code, "code must not be null")), null, false, false);
        this.code = code;
    }

    public String code() {
        return code.name();
    }

    private static String message(Code code) {
        return switch (code) {
            case WORKFLOW_START_INPUT_CONTRACT_REQUIRED -> "Workflow START input contract is required";
            case WORKFLOW_START_INPUT_CONTRACT_INVALID -> "Workflow START input contract is invalid";
            case WORKFLOW_DATA_CONTRACT_LIMIT -> "Workflow data contract limit exceeded";
        };
    }
}
