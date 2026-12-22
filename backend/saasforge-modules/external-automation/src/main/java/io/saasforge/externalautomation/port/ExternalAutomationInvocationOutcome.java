package io.saasforge.externalautomation.port;

import io.saasforge.managedfunction.domain.InvocationMode;

import java.time.Instant;
import java.util.Objects;

public sealed interface ExternalAutomationInvocationOutcome {

    record Completed(ExternalAutomationExecutionResult result) implements ExternalAutomationInvocationOutcome {

        public Completed {
            Objects.requireNonNull(result, "result must not be null");
        }
    }

    record Accepted(
            String providerRequestId,
            Instant acceptedAt,
            InvocationMode invocationMode
    ) implements ExternalAutomationInvocationOutcome {

        public Accepted {
            Objects.requireNonNull(acceptedAt, "acceptedAt must not be null");
            Objects.requireNonNull(invocationMode, "invocationMode must not be null");
        }
    }

    record AcceptanceUnknown(
            String safeErrorSummary,
            InvocationMode invocationMode
    ) implements ExternalAutomationInvocationOutcome {

        public AcceptanceUnknown {
            safeErrorSummary = requireSafeSummary(safeErrorSummary);
            Objects.requireNonNull(invocationMode, "invocationMode must not be null");
        }
    }

    record Rejected(String safeErrorCode, String safeErrorSummary) implements ExternalAutomationInvocationOutcome {

        public Rejected {
            safeErrorCode = requireSafeSummary(safeErrorCode);
            safeErrorSummary = requireSafeSummary(safeErrorSummary);
        }
    }

    private static String requireSafeSummary(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("safe error details must not be blank");
        }
        return value;
    }
}
