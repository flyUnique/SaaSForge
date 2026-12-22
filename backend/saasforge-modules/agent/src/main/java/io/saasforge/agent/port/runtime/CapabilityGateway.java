package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.session.AgentScopeInvocation;

import java.util.Objects;

public interface CapabilityGateway {

    String BINDING_CHECK_UNSUPPORTED = "AGENT_CAPABILITY_BINDING_CHECK_UNSUPPORTED";

    CapabilityDispatchResult dispatch(CapabilityDispatchCommand command);

    default CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected
    ) {
        CapabilityDispatchCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(expected, "expected must not be null");
        return new CapabilityRejected(
                requiredCommand.toolCallId(),
                BINDING_CHECK_UNSUPPORTED,
                BINDING_CHECK_UNSUPPORTED
        );
    }

    default CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected,
            AgentScopeInvocation invocation) {
        throw new UnsupportedOperationException("AGENT_NATIVE_TOOL_GATEWAY_UNAVAILABLE");
    }
}
