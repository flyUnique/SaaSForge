package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.domain.InvocationMode;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Maps managed-function invocation outcomes onto async-job results.
 *
 * <p>Only {@link InvocationMode#ASYNC} targets may enter {@code WAITING_CALLBACK}.
 * SYNC has no writeback channel, so uncertain or accepted-without-result outcomes
 * fail permanently instead of waiting for a callback that will never arrive.</p>
 */
final class ExternalAutomationInvocationOutcomeMapper {

    private ExternalAutomationInvocationOutcomeMapper() {
    }

    static AsyncJobResult map(
            ExternalAutomationInvocationOutcome outcome,
            Function<ExternalAutomationExecutionResult, AsyncJobResult> completedMapper
    ) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(completedMapper, "completedMapper must not be null");
        return switch (outcome) {
            case ExternalAutomationInvocationOutcome.Completed completed -> completedMapper.apply(completed.result());
            case ExternalAutomationInvocationOutcome.Accepted accepted when accepted.invocationMode() == InvocationMode.ASYNC ->
                    AsyncJobResult.waitingForCallback(
                            "external automation accepted",
                            Map.of("providerRequestId", accepted.providerRequestId())
                    );
            case ExternalAutomationInvocationOutcome.Accepted accepted ->
                    AsyncJobResult.permanentFailure(
                            "sync invocation returned accepted without result",
                            Map.of("providerRequestId", Objects.toString(accepted.providerRequestId(), ""))
                    );
            case ExternalAutomationInvocationOutcome.AcceptanceUnknown unknown
                    when unknown.invocationMode() == InvocationMode.ASYNC ->
                    AsyncJobResult.waitingForCallback(
                            "external automation acceptance is unknown",
                            Map.of("safeErrorSummary", unknown.safeErrorSummary())
                    );
            case ExternalAutomationInvocationOutcome.AcceptanceUnknown unknown ->
                    AsyncJobResult.permanentFailure(
                            unknown.safeErrorSummary(),
                            Map.of("safeErrorSummary", unknown.safeErrorSummary())
                    );
            case ExternalAutomationInvocationOutcome.Rejected rejected ->
                    AsyncJobResult.permanentFailure(rejected.safeErrorSummary());
        };
    }
}
