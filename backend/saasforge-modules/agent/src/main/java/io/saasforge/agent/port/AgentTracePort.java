package io.saasforge.agent.port;

import java.util.Objects;

public interface AgentTracePort {

    AgentTraceScope start(String operation, AgentTraceAttributes attributes);

    static AgentTracePort noop() {
        return NoopAgentTracePort.INSTANCE;
    }

    final class NoopAgentTracePort implements AgentTracePort {

        private static final NoopAgentTracePort INSTANCE = new NoopAgentTracePort();

        private NoopAgentTracePort() {
        }

        @Override
        public AgentTraceScope start(String operation, AgentTraceAttributes attributes) {
            if (operation == null || operation.isBlank()) {
                throw new IllegalArgumentException("operation must not be blank");
            }
            Objects.requireNonNull(attributes, "attributes must not be null");
            return AgentTraceScope.noop();
        }
    }
}
