package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.domain.InvocationMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationInvocationOutcomeMapperTest {

    @Test
    void syncAcceptanceUnknownIsPermanentFailureNotWaitingCallback() {
        AsyncJobResult result = ExternalAutomationInvocationOutcomeMapper.map(
                new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                        "direct HTTP invocation response was uncertain",
                        InvocationMode.SYNC
                ),
                completed -> AsyncJobResult.success(Map.of())
        );

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("direct HTTP invocation response was uncertain");
        assertThat(result.resultPayload()).containsEntry(
                "safeErrorSummary",
                "direct HTTP invocation response was uncertain"
        );
    }

    @Test
    void asyncAcceptanceUnknownWaitsForCallback() {
        AsyncJobResult result = ExternalAutomationInvocationOutcomeMapper.map(
                new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                        "provider response was uncertain",
                        InvocationMode.ASYNC
                ),
                completed -> AsyncJobResult.success(Map.of())
        );

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_CALLBACK);
        assertThat(result.errorMessage()).isEqualTo("external automation acceptance is unknown");
    }

    @Test
    void syncAcceptedIsPermanentFailure() {
        AsyncJobResult result = ExternalAutomationInvocationOutcomeMapper.map(
                new ExternalAutomationInvocationOutcome.Accepted(
                        "provider-1",
                        Instant.parse("2026-07-25T00:00:00Z"),
                        InvocationMode.SYNC
                ),
                completed -> AsyncJobResult.success(Map.of())
        );

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void asyncAcceptedWaitsForCallback() {
        AsyncJobResult result = ExternalAutomationInvocationOutcomeMapper.map(
                new ExternalAutomationInvocationOutcome.Accepted(
                        "provider-1",
                        Instant.parse("2026-07-25T00:00:00Z"),
                        InvocationMode.ASYNC
                ),
                completed -> AsyncJobResult.success(Map.of())
        );

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.WAITING_CALLBACK);
        assertThat(result.resultPayload()).containsEntry("providerRequestId", "provider-1");
    }

    @Test
    void completedDelegatesToProcessor() {
        ExternalAutomationExecutionResult executionResult = new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "ok", "hk-cr", "account.verify", "v1", null, Map.of(), List.of(), List.of(), null, null, null);

        AsyncJobResult result = ExternalAutomationInvocationOutcomeMapper.map(
                new ExternalAutomationInvocationOutcome.Completed(executionResult),
                completed -> AsyncJobResult.success(Map.of("delegated", true))
        );

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload()).containsEntry("delegated", true);
    }
}
