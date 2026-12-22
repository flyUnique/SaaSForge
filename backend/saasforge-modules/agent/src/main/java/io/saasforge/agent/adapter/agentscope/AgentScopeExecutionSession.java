package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.adapter.agentscope.state.ScopedAgentStateStore;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;

import java.util.List;
import java.util.Objects;

/** Per-delivery SDK objects, never shared with subscribers or another worker. */
public record AgentScopeExecutionSession(
        HarnessAgent harness,
        ScopedAgentStateStore store,
        RuntimeContext context,
        List<Msg> input,
        boolean structuredOutput)
        implements AutoCloseable {
    @FunctionalInterface
    public interface Factory {
        AgentScopeExecutionSession open(AgentScopeInvocation invocation, boolean firstExecution);
    }

    public AgentScopeExecutionSession {
        Objects.requireNonNull(harness);
        Objects.requireNonNull(store);
        Objects.requireNonNull(context);
        input = List.copyOf(input);
    }

    @Override
    public void close() {
        harness.close();
    }
}
