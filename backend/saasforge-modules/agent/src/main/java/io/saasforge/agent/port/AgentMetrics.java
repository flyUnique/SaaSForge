package io.saasforge.agent.port;

import java.time.Duration;
import java.util.Objects;

public interface AgentMetrics {

    void recordRunTransition(String status, String outcome);

    void recordModelTurn(
            String providerCode,
            String outcome,
            long promptTokens,
            long completionTokens,
            Duration duration
    );

    void recordToolCall(String capabilityCode, String outcome, Duration duration);

    void recordApproval(String action, String outcome);

    void recordPolicyMutation(String action, String outcome);

    static AgentMetrics noop() {
        return NoopAgentMetrics.INSTANCE;
    }

    final class NoopAgentMetrics implements AgentMetrics {

        private static final NoopAgentMetrics INSTANCE = new NoopAgentMetrics();

        private NoopAgentMetrics() {
        }

        @Override
        public void recordRunTransition(String status, String outcome) {
            require(status, "status");
            require(outcome, "outcome");
        }

        @Override
        public void recordModelTurn(
                String providerCode,
                String outcome,
                long promptTokens,
                long completionTokens,
                Duration duration
        ) {
            require(providerCode, "providerCode");
            require(outcome, "outcome");
            Objects.requireNonNull(duration, "duration must not be null");
        }

        @Override
        public void recordToolCall(String capabilityCode, String outcome, Duration duration) {
            require(capabilityCode, "capabilityCode");
            require(outcome, "outcome");
            Objects.requireNonNull(duration, "duration must not be null");
        }

        @Override
        public void recordApproval(String action, String outcome) {
            require(action, "action");
            require(outcome, "outcome");
        }

        @Override
        public void recordPolicyMutation(String action, String outcome) {
            require(action, "action");
            require(outcome, "outcome");
        }

        private static void require(String value, String fieldName) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(fieldName + " must not be blank");
            }
        }
    }
}
