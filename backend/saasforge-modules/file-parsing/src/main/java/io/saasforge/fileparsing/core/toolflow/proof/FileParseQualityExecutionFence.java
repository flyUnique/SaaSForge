package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.time.Instant;

/** Actual physical parent invocation captured by the native entry; no Flow generation or attempt is manufactured. */
public record FileParseQualityExecutionFence(Long jobId, int physicalJobAttempt, long ownerGeneration, Instant deadline) {
    public FileParseQualityExecutionFence {
        jobId = FileParseFlowContracts.positiveId(jobId);
        deadline = DatabaseTimestampPrecision.microseconds(java.util.Objects.requireNonNull(deadline));
        if (physicalJobAttempt < 1 || ownerGeneration < 0) throw new IllegalArgumentException("FLOW_QUALITY_EXECUTION_FENCE_INVALID");
    }
}
