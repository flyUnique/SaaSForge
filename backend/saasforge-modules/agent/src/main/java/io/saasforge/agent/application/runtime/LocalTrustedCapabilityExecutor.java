package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.CapabilityResults;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;

import java.util.List;
import java.util.Objects;

public final class LocalTrustedCapabilityExecutor implements CapabilityExecutor {

    private static final String HANDLER_UNAVAILABLE = "AGENT_LOCAL_TRUSTED_HANDLER_UNAVAILABLE";
    private static final String HANDLER_AMBIGUOUS = "AGENT_LOCAL_TRUSTED_HANDLER_AMBIGUOUS";

    private final List<LocalTrustedCapabilityHandler> handlers;

    public LocalTrustedCapabilityExecutor(List<LocalTrustedCapabilityHandler> handlers) {
        this.handlers = AgentContracts.copyList(handlers == null ? List.of() : handlers, "handlers");
    }

    @Override
    public AgentCapabilityExecutionTarget executionTarget() {
        return AgentCapabilityExecutionTarget.LOCAL_TRUSTED;
    }

    @Override
    public boolean supports(AgentCapabilityVersion capabilityVersion) {
        var version = Objects.requireNonNull(capabilityVersion, "capabilityVersion must not be null");
        return version.executionTarget() == AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                && handlers.stream().filter(handler -> handler.supports(version)).count() == 1;
    }

    @Override
    public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
        CapabilityExecutionCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        List<LocalTrustedCapabilityHandler> matchedHandlers = handlers.stream()
                .filter(handler -> handler.supports(requiredCommand.capabilityVersion()))
                .toList();
        if (matchedHandlers.isEmpty()) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), HANDLER_UNAVAILABLE);
        }
        if (matchedHandlers.size() > 1) {
            return CapabilityResults.rejected(requiredCommand.toolCallId(), HANDLER_AMBIGUOUS);
        }
        return Objects.requireNonNull(
                matchedHandlers.getFirst().execute(requiredCommand),
                "local trusted capability handler result must not be null"
        );
    }
}
