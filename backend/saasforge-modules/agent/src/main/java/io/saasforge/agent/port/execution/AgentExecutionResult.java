package io.saasforge.agent.port.execution;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public sealed interface AgentExecutionResult {
    private static String requireSafeCode(String code, String name) {
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,99}"))
            throw new IllegalArgumentException("AGENT_SAFE_CODE_INVALID");
        return code;
    }

    record Completed(Long runId, Long finalMessageId, long eventSequence)
            implements AgentExecutionResult {
        public Completed {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            if (finalMessageId != null) {
                finalMessageId = AgentContracts.requirePositiveId(finalMessageId, "finalMessageId");
            }
            eventSequence = AgentContracts.requireNonNegative(eventSequence, "eventSequence");
        }
    }

    record Waiting(Long runId, AgentRunStatus status, String safeCode, Long approvalId)
            implements AgentExecutionResult {
        public Waiting {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            Objects.requireNonNull(status, "status must not be null");
            safeCode = requireSafeCode(safeCode, "safeCode");
            if (approvalId != null) {
                approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
            }
        }
    }

    record RetryableFailure(Long runId, String safeCode) implements AgentExecutionResult {
        public RetryableFailure {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            safeCode = requireSafeCode(safeCode, "safeCode");
        }
    }

    record PermanentFailure(Long runId, String safeCode) implements AgentExecutionResult {
        public PermanentFailure {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            safeCode = requireSafeCode(safeCode, "safeCode");
        }
    }

    record Cancelled(Long runId, String safeCode) implements AgentExecutionResult {
        public Cancelled {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            safeCode = requireSafeCode(safeCode, "safeCode");
        }
    }

    record Expired(Long runId, String safeCode) implements AgentExecutionResult {
        public Expired {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            safeCode = requireSafeCode(safeCode, "safeCode");
        }
    }
}
