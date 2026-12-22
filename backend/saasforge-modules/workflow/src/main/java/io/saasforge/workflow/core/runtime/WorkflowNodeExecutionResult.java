package io.saasforge.workflow.core.runtime;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public sealed interface WorkflowNodeExecutionResult
        permits WorkflowNodeExecutionResult.Succeeded,
                WorkflowNodeExecutionResult.WaitingSignal,
                WorkflowNodeExecutionResult.WaitingTimer,
                WorkflowNodeExecutionResult.WaitingApproval,
                WorkflowNodeExecutionResult.RetryableFailure,
                WorkflowNodeExecutionResult.TerminalFailure {

    record Succeeded(
            Map<String, Object> outputRefs,
            List<String> selectedPorts,
            Map<String, Object> usage
    ) implements WorkflowNodeExecutionResult {

        public Succeeded {
            outputRefs = WorkflowRuntimeContracts.copyMap(outputRefs, "outputRefs");
            selectedPorts = WorkflowRuntimeContracts.copyList(selectedPorts, "selectedPorts");
            selectedPorts.forEach(port -> WorkflowRuntimeContracts.requireText(port, "selectedPort"));
            usage = WorkflowRuntimeContracts.copyMap(usage, "usage");
        }
    }

    record WaitingSignal(
            String signalType,
            String correlationKey,
            Map<String, Object> inputSchema,
            Instant deadline
    ) implements WorkflowNodeExecutionResult {

        public WaitingSignal {
            signalType = WorkflowRuntimeContracts.requireText(signalType, "signalType");
            correlationKey = WorkflowRuntimeContracts.requireText(correlationKey, "correlationKey");
            inputSchema = WorkflowRuntimeContracts.copyMap(inputSchema, "inputSchema");
        }
    }

    record WaitingTimer(WorkflowWaitConfig.Mode mode, Instant resumeAt) implements WorkflowNodeExecutionResult {
        public WaitingTimer {
            if (mode != WorkflowWaitConfig.Mode.DELAY && mode != WorkflowWaitConfig.Mode.UNTIL) {
                throw new IllegalArgumentException("Timer requires DELAY or UNTIL mode");
            }
            Objects.requireNonNull(resumeAt, "resumeAt");
        }
    }

    record WaitingApproval(
            Map<String, Object> policy,
            Map<String, Object> assigneePolicy,
            Map<String, Object> decisionSchema,
            Instant deadline
    ) implements WorkflowNodeExecutionResult {

        public WaitingApproval {
            policy = WorkflowRuntimeContracts.copyMap(policy, "policy");
            assigneePolicy = WorkflowRuntimeContracts.copyMap(assigneePolicy, "assigneePolicy");
            decisionSchema = WorkflowRuntimeContracts.copyMap(decisionSchema, "decisionSchema");
            Objects.requireNonNull(deadline, "deadline must not be null");
        }
    }

    record RetryableFailure(
            String errorCode,
            String category,
            Instant retryAfter
    ) implements WorkflowNodeExecutionResult {

        public RetryableFailure {
            errorCode = WorkflowRuntimeContracts.requireText(errorCode, "errorCode");
            category = WorkflowRuntimeContracts.requireText(category, "category");
            Objects.requireNonNull(retryAfter, "retryAfter must not be null");
        }
    }

    record TerminalFailure(
            String errorCode,
            String safeSummary
    ) implements WorkflowNodeExecutionResult {

        public TerminalFailure {
            errorCode = WorkflowRuntimeContracts.requireText(errorCode, "errorCode");
            safeSummary = WorkflowRuntimeContracts.requireText(safeSummary, "safeSummary");
        }
    }
}
