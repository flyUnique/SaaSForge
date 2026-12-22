package io.saasforge.agent.adapter.metrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerAgentMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerAgentMetrics metrics = new MicrometerAgentMetrics(registry);

    @Test
    void recordsOnlyBoundedLowCardinalityTags() {
        metrics.recordRunTransition("RUNNING", "accepted");
        metrics.recordRunTransition("bad status / 501", "provider stack trace");
        metrics.recordModelTurn("openai-main", "succeeded", 123, 45, Duration.ofMillis(25));
        metrics.recordToolCall("todo.create", "approval_required", Duration.ofMillis(7));
        metrics.recordApproval("consume", "rejected");
        metrics.recordPolicyMutation("update", "succeeded");

        assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags())
                .extracting(tag -> tag.getKey())
                .doesNotContain(
                        "tenant",
                        "tenant_id",
                        "app_id",
                        "principal_id",
                        "user_id",
                        "run_id",
                        "thread_id",
                        "trace_id",
                        "error",
                        "message"
                ));
        assertThat(registry.counter(
                "saasforge.agent.run.transitions",
                "status", "RUNNING",
                "outcome", "accepted"
        ).count()).isEqualTo(1);
        assertThat(registry.counter(
                "saasforge.agent.run.transitions",
                "status", "UNKNOWN",
                "outcome", "unknown"
        ).count()).isEqualTo(1);
        assertThat(registry.get("saasforge.agent.model.turns").timer().count()).isEqualTo(1);
        assertThat(registry.counter("saasforge.agent.model.tokens", "kind", "prompt").count()).isEqualTo(123);
        assertThat(registry.counter("saasforge.agent.model.tokens", "kind", "completion").count()).isEqualTo(45);
        assertThat(registry.get("saasforge.agent.tool.calls").timer().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.agent.approvals").counter().count()).isEqualTo(1);
        assertThat(registry.get("saasforge.agent.policy.mutations").counter().count()).isEqualTo(1);
    }

    @Test
    void acceptsRuntimeOutcomesUsedByAgentServices() {
        metrics.recordRunTransition("RUNNING", "started");
        metrics.recordRunTransition("WAITING_APPROVAL", "waiting_approval");
        metrics.recordModelTurn("gpt-test", "final", 12, 3, Duration.ofMillis(2));
        metrics.recordModelTurn("gpt-test", "tool_intent", 10, 2, Duration.ofMillis(1));
        metrics.recordToolCall("todo.create", "success", Duration.ZERO);
        metrics.recordToolCall("todo.create", "failure", Duration.ZERO);
        metrics.recordApproval("approve", "success");
        metrics.recordPolicyMutation("replace", "success");

        assertThat(registry.counter(
                "saasforge.agent.run.transitions",
                "status", "RUNNING",
                "outcome", "started"
        ).count()).isEqualTo(1);
        assertThat(registry.counter(
                "saasforge.agent.run.transitions",
                "status", "WAITING_APPROVAL",
                "outcome", "waiting_approval"
        ).count()).isEqualTo(1);
        assertThat(registry.find("saasforge.agent.model.turns")
                .tag("provider", "configured")
                .tag("outcome", "final")
                .timer()
                .count()).isEqualTo(1);
        assertThat(registry.find("saasforge.agent.model.turns")
                .tag("provider", "configured")
                .tag("outcome", "tool_intent")
                .timer()
                .count()).isEqualTo(1);
        assertThat(registry.find("saasforge.agent.tool.calls")
                .tag("capability", "configured")
                .tag("outcome", "success")
                .timer()
                .count()).isEqualTo(1);
        assertThat(registry.find("saasforge.agent.tool.calls")
                .tag("capability", "configured")
                .tag("outcome", "failure")
                .timer()
                .count()).isEqualTo(1);
        assertThat(registry.counter(
                "saasforge.agent.approvals",
                "action", "approve",
                "outcome", "success"
        ).count()).isEqualTo(1);
        assertThat(registry.counter(
                "saasforge.agent.policy.mutations",
                "action", "replace",
                "outcome", "success"
        ).count()).isEqualTo(1);
    }

    @Test
    void callerSuppliedProviderAndCapabilityNamesCannotCreateUnboundedSeries() {
        for (int index = 0; index < 200; index++) {
            metrics.recordModelTurn(
                    "tenant-provider-" + index,
                    "succeeded",
                    0,
                    0,
                    Duration.ZERO);
            metrics.recordToolCall(
                    "tenant.capability." + index, "success", Duration.ZERO);
        }

        assertThat(registry.find("saasforge.agent.model.turns").timers()).hasSize(1);
        assertThat(registry.find("saasforge.agent.tool.calls").timers()).hasSize(1);
        assertThat(registry.find("saasforge.agent.model.turns").tag("provider", "configured").timer())
                .isNotNull();
        assertThat(registry.find("saasforge.agent.tool.calls").tag("capability", "configured").timer())
                .isNotNull();
    }
}
