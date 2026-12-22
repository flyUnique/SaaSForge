package io.saasforge.app.agent.workflow;

import io.saasforge.agent.application.runtime.DefaultCapabilityGateway;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.AgentTracePort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

public final class DefaultAgentWorkflowToolCapabilityDispatcher implements AgentWorkflowToolCapabilityDispatcher {

    private final DefaultCapabilityGateway gateway;

    public DefaultAgentWorkflowToolCapabilityDispatcher(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors,
            Clock clock,
            AgentMetrics metrics,
            AgentTracePort tracePort
    ) {
        this.gateway = new DefaultCapabilityGateway(
                Objects.requireNonNull(capabilities, "capabilities must not be null"),
                executors == null ? List.of() : List.copyOf(executors),
                null,
                null,
                Objects.requireNonNull(clock, "clock must not be null"),
                Objects.requireNonNull(metrics, "metrics must not be null"),
                Objects.requireNonNull(tracePort, "tracePort must not be null")
        );
    }

    @Override
    public boolean supportsStandaloneReadOnlySamples() {
        // This gateway has no Agent persistence, approval, release-policy or budget ports.
        return true;
    }

    @Override
    public CapabilityDispatchResult dispatch(CapabilityDispatchCommand command) {
        return gateway.dispatch(command);
    }

    @Override
    public CapabilityDispatchResult dispatchWorkflow(CapabilityDispatchCommand command, WorkflowMcpExecutionProof proof) {
        return gateway.dispatchExternal(command, proof);
    }

    @Override
    public CapabilityDispatchResult dispatch(
            CapabilityDispatchCommand command,
            ExpectedCapabilityBinding expected
    ) {
        return gateway.dispatch(command, expected);
    }
}
