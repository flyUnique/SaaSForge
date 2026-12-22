package io.saasforge.agent.adapter.metrics;

import io.saasforge.agent.port.AgentMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class MicrometerAgentMetrics implements AgentMetrics {

    private static final Set<String> RUN_STATUSES = Set.of(
            "QUEUED",
            "RUNNING",
            "WAITING_APPROVAL",
            "CANCEL_REQUESTED",
            "SUCCEEDED",
            "FAILED",
            "CANCELLED",
            "EXPIRED"
    );
    private static final Set<String> OUTCOMES = Set.of(
            "accepted",
            "started",
            "resumed",
            "waiting_approval",
            "cancel_requested",
            "succeeded",
            "success",
            "failed",
            "failure",
            "cancelled",
            "expired",
            "rejected",
            "approval_required",
            "waiting",
            "replayed",
            "final",
            "tool_intent",
            "in_progress",
            "redacted",
            "unknown"
    );
    private static final Set<String> APPROVAL_ACTIONS = Set.of("wait", "consume", "expire", "reject", "approve", "unknown");
    private static final Set<String> POLICY_ACTIONS = Set.of("create", "replace", "update", "activate", "retire", "unknown");

    private final MeterRegistry registry;

    public MicrometerAgentMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void recordRunTransition(String status, String outcome) {
        Counter.builder("saasforge.agent.run.transitions")
                .tag("status", boundedUpper(status, RUN_STATUSES))
                .tag("outcome", boundedLower(outcome, OUTCOMES))
                .register(registry)
                .increment();
    }

    @Override
    public void recordModelTurn(
            String providerCode,
            String outcome,
            long promptTokens,
            long completionTokens,
            Duration duration
    ) {
        Timer.builder("saasforge.agent.model.turns")
                .tag("provider", configured(providerCode))
                .tag("outcome", boundedLower(outcome, OUTCOMES))
                .register(registry)
                .record(nonNegative(duration));
        increment("prompt", promptTokens);
        increment("completion", completionTokens);
    }

    @Override
    public void recordToolCall(String capabilityCode, String outcome, Duration duration) {
        Timer.builder("saasforge.agent.tool.calls")
                .tag("capability", configured(capabilityCode))
                .tag("outcome", boundedLower(outcome, OUTCOMES))
                .register(registry)
                .record(nonNegative(duration));
    }

    @Override
    public void recordApproval(String action, String outcome) {
        Counter.builder("saasforge.agent.approvals")
                .tag("action", boundedLower(action, APPROVAL_ACTIONS))
                .tag("outcome", boundedLower(outcome, OUTCOMES))
                .register(registry)
                .increment();
    }

    @Override
    public void recordPolicyMutation(String action, String outcome) {
        Counter.builder("saasforge.agent.policy.mutations")
                .tag("action", boundedLower(action, POLICY_ACTIONS))
                .tag("outcome", boundedLower(outcome, OUTCOMES))
                .register(registry)
                .increment();
    }

    private void increment(String kind, long count) {
        if (count <= 0) {
            return;
        }
        Counter.builder("saasforge.agent.model.tokens")
                .tag("kind", kind)
                .register(registry)
                .increment(count);
    }

    private static Duration nonNegative(Duration duration) {
        Duration requiredDuration = Objects.requireNonNull(duration, "duration must not be null");
        if (requiredDuration.isNegative()) {
            return Duration.ZERO;
        }
        return requiredDuration;
    }

    private static String boundedUpper(String value, Set<String> allowed) {
        if (value == null) {
            return "UNKNOWN";
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return allowed.contains(normalized) ? normalized : "UNKNOWN";
    }

    private static String boundedLower(String value, Set<String> allowed) {
        if (value == null) {
            return "unknown";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return allowed.contains(normalized) ? normalized : "unknown";
    }

    private static String configured(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return "configured";
    }
}
