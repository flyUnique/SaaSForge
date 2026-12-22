package io.saasforge.sandbox.application.execution;

import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import java.time.Instant;
import java.util.Objects;

/** Caller-tightened original native window and transfer budgets; no credential or authority is carried here. */
public record SandboxExecutionLimits(Instant deadline,long maximumInputBytes,long maximumOutputBytes,long maximumInlineOutputBytes,
        io.saasforge.sandbox.application.SandboxMetadataSelection selection) {
    public SandboxExecutionLimits(Instant deadline, long maximumInputBytes, long maximumOutputBytes, long maximumInlineOutputBytes) {
        this(deadline, maximumInputBytes, maximumOutputBytes, maximumInlineOutputBytes, null);
    }

    public SandboxExecutionLimits {
        deadline=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(deadline));
        if(maximumInputBytes<1 || maximumInputBytes>67108864 || maximumOutputBytes<1 || maximumOutputBytes>67108864
                || maximumInlineOutputBytes<1 || maximumInlineOutputBytes>maximumOutputBytes)
            throw new IllegalArgumentException("invalid Sandbox native execution budgets");
    }
}
