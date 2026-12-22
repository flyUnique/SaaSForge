package io.saasforge.workflow.core.runtime;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNodeAttemptContractTest {
    @Test
    void runningAttemptRequiresAnExplicitLeaseAndFence() {
        assertThatThrownBy(() -> running(null, 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> running(Instant.EPOCH.plusSeconds(300), null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static WorkflowNodeAttempt running(Instant lease, Long fence) {
        return new WorkflowNodeAttempt(11L, 2L, 13L, 14L, 1, WorkflowNodeAttemptStatus.RUNNING,
                "TOOL", "test", "digest", "idempotency", null, null, fence, lease, Instant.EPOCH, null,
                Map.of(), Map.of(), Map.of(), Map.of(), Instant.EPOCH, Instant.EPOCH, 0);
    }
}
