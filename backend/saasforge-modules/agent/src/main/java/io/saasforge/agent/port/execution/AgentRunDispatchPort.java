package io.saasforge.agent.port.execution;

@FunctionalInterface
public interface AgentRunDispatchPort {
    AgentRunDispatchResult dispatch(AgentRunDispatchRequest request);
}
