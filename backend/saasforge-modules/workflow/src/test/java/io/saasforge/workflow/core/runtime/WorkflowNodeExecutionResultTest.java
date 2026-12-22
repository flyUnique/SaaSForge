package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowNodeType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNodeExecutionResultTest {

    @Test
    void successResultCopiesSelectedPortsAndOutputRefs() {
        WorkflowNodeExecutionResult.Succeeded result = new WorkflowNodeExecutionResult.Succeeded(
                Map.of("artifact", "file:1001"),
                List.of("approved"),
                Map.of("tokens", 120)
        );

        assertThat(result.outputRefs()).containsEntry("artifact", "file:1001");
        assertThat(result.selectedPorts()).containsExactly("approved");
        assertThat(result.usage()).containsEntry("tokens", 120);
    }

    @Test
    void waitingSignalRequiresCorrelationKey() {
        assertThatThrownBy(() -> new WorkflowNodeExecutionResult.WaitingSignal(
                "external.callback",
                " ",
                Map.of("type", "object"),
                Instant.parse("2026-08-25T10:00:00Z")
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("correlationKey must not be blank");
    }

    @Test
    void nodeRunCopiesMutableRuntimeFactsAndRequiresActivationKey() {
        Map<String, Object> inputRefs = new HashMap<>();
        inputRefs.put("company", "company:1001");
        List<String> selectedPorts = new ArrayList<>();
        selectedPorts.add("approved");

        WorkflowNodeRun run = new WorkflowNodeRun(
                9001L,
                2L,
                8001L,
                "profile",
                WorkflowNodeType.FORM,
                "release:profile:0",
                0,
                WorkflowIterationPath.ROOT,
                null,
                null,
                WorkflowNodeRunStatus.READY,
                inputRefs,
                Map.of(),
                selectedPorts,
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                Instant.parse("2026-08-25T10:00:00Z"),
                null,
                null,
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0
        );

        inputRefs.put("extra", "ignored");
        selectedPorts.add("rejected");

        assertThat(run.inputRefs()).containsOnly(Map.entry("company", "company:1001"));
        assertThat(run.selectedPorts()).containsExactly("approved");
        assertThatThrownBy(() -> new WorkflowNodeRun(
                9002L,
                2L,
                8001L,
                "profile",
                WorkflowNodeType.FORM,
                " ",
                0,
                WorkflowIterationPath.ROOT,
                null,
                null,
                WorkflowNodeRunStatus.READY,
                Map.of(),
                Map.of(),
                List.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("activationKey must not be blank");
    }

    @Test
    void attemptRequiresPositiveAttemptNoAndIdempotencyKey() {
        assertThatThrownBy(() -> new WorkflowNodeAttempt(7001L,
                2L,
                8001L,
                9001L,
                0,
                WorkflowNodeAttemptStatus.QUEUED,
                "AGENT",
                "agent:1001",
                "digest",
                "attempt-key",
                null,
                null,
                null,
                null,
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attemptNo must be positive");

        assertThatThrownBy(() -> new WorkflowNodeAttempt(7001L,
                2L,
                8001L,
                9001L,
                1,
                WorkflowNodeAttemptStatus.QUEUED,
                "AGENT",
                "agent:1001",
                "digest",
                " ",
                null,
                null,
                null,
                null,
                null,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T09:59:00Z"),
                0)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idempotencyKey must not be blank");
    }

    @Test
    void tokenCopiesPayloadRefsAndRequiresTokenKey() {
        Map<String, Object> payloadRefs = new HashMap<>();
        payloadRefs.put("payload", "json:1");

        WorkflowToken token = new WorkflowToken(
                6001L,
                2L,
                8001L,
                "token:start:profile",
                9001L,
                "start",
                "ok",
                "profile",
                null,
                null,
                0,
                WorkflowIterationPath.ROOT,
                "AVAILABLE",
                payloadRefs,
                Instant.parse("2026-08-25T09:59:00Z"),
                null
        );

        payloadRefs.put("extra", "ignored");

        assertThat(token.payloadRefs()).containsOnly(Map.entry("payload", "json:1"));
        assertThatThrownBy(() -> new WorkflowToken(
                6002L,
                2L,
                8001L,
                " ",
                null,
                null,
                null,
                "profile",
                null,
                null,
                0,
                WorkflowIterationPath.ROOT,
                "AVAILABLE",
                Map.of(),
                Instant.parse("2026-08-25T09:59:00Z"),
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tokenKey must not be blank");
    }
}
