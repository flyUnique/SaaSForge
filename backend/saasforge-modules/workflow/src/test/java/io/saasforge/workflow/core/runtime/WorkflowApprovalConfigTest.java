package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowApprovalConfigTest {
    private static final Instant NOW = Instant.parse("2026-09-08T00:00:00Z");

    @Test
    void relativeDeadlineUsesActivationAndDecisionSchemaContainsOnlyCanonicalActionKeys() {
        Map<String, Object> config = config(Map.of("mode", "RELATIVE", "seconds", 3600));
        var result = execute(config);
        assertThat(result.deadline()).isEqualTo(NOW.plusSeconds(3600));
        assertThat(result.decisionSchema()).isEqualTo(Map.of("ports", List.of("approved", "rejected")));
    }

    @Test
    void absoluteDeadlineIsPreservedAndLegacyDeadlineFieldsAreRejected() {
        assertThat(execute(config(Map.of("mode", "ABSOLUTE", "at", NOW.plusSeconds(20).toString()))).deadline())
                .isEqualTo(NOW.plusSeconds(20));
        assertThatThrownBy(() -> execute(Map.of("policy", Map.of("mode", "FIRST_DECISION"),
                "assigneePolicy", Map.of("userIds", List.of("1")), "deadlineSeconds", 3600)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private Map<String, Object> config(Map<String, Object> deadline) {
        return Map.of("policy", Map.of("mode", "FIRST_DECISION"),
                "assigneePolicy", Map.of("userIds", List.of("1")), "deadline", deadline);
    }

    private WorkflowNodeExecutionResult.WaitingApproval execute(Map<String, Object> config) {
        var node = new WorkflowNodeTemplate("approval", "Approval", WorkflowNodeType.APPROVAL,
                WorkflowOwnerType.PLATFORM, "approval", 1, false, Map.of(), Map.of(), config, Map.of());
        var executor = new WorkflowApprovalNodeExecutorResolver(Clock.fixed(NOW.plusSeconds(30), ZoneOffset.UTC))
                .resolve(node).orElseThrow();
        return (WorkflowNodeExecutionResult.WaitingApproval) executor.execute(new WorkflowNodeExecutionContext(
                1L, 2L, 3L, "approval", WorkflowNodeType.APPROVAL, Map.of(), config, Map.of(), 1, NOW));
    }
}
