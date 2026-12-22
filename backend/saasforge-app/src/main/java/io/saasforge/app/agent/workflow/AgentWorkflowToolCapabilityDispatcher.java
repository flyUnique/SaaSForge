package io.saasforge.app.agent.workflow;

import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;

import java.util.Objects;

@FunctionalInterface
public interface AgentWorkflowToolCapabilityDispatcher {

    String BINDING_CHECK_UNSUPPORTED = "AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED";

    CapabilityDispatchResult dispatch(CapabilityDispatchCommand command);

    default CapabilityDispatchResult dispatchWorkflow(CapabilityDispatchCommand command, WorkflowMcpExecutionProof proof) {
        return dispatch(command);
    }

    /** Whether checked dispatch accepts standalone correlations without Agent/Workflow runtime records. */
    default boolean supportsStandaloneReadOnlySamples() {
        return false;
    }

    default CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected
    ) {
        CapabilityDispatchCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(expected, "expected must not be null");
        return new CapabilityRejected(
                requiredCommand.toolCallId(),
                BINDING_CHECK_UNSUPPORTED,
                BINDING_CHECK_UNSUPPORTED
        );
    }
}
