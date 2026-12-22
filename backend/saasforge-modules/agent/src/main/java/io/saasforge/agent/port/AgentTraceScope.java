package io.saasforge.agent.port;

public interface AgentTraceScope extends AutoCloseable {

    void succeed();

    void fail(String safeCode);

    @Override
    void close();

    static AgentTraceScope noop() {
        return NoopAgentTraceScope.INSTANCE;
    }

    final class NoopAgentTraceScope implements AgentTraceScope {

        private static final NoopAgentTraceScope INSTANCE = new NoopAgentTraceScope();

        private NoopAgentTraceScope() {
        }

        @Override
        public void succeed() {
        }

        @Override
        public void fail(String safeCode) {
            if (safeCode == null || safeCode.isBlank()) {
                throw new IllegalArgumentException("safeCode must not be blank");
            }
        }

        @Override
        public void close() {
        }
    }
}
