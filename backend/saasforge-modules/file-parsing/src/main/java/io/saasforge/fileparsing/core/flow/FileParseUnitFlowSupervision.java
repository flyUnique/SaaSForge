package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import java.time.Instant;
import java.util.Objects;

/** Server-restored native Flow/window facts, independent of the coordinating Job's physical attempt. */
public record FileParseUnitFlowSupervision(FileParseFlowRunRef flow, long generation, int attempt,
        long flowGeneration, Long parentJobId, int executionWindowNo, Instant deadline, String inputDigest, String planDigest) {
    public FileParseUnitFlowSupervision {
        Objects.requireNonNull(flow); deadline=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline);
        parentJobId = FileParseFlowContracts.positiveId(parentJobId);
        inputDigest = FileParseFlowContracts.digest(inputDigest); planDigest = FileParseFlowContracts.digest(planDigest);
        if (generation < 0 || attempt < 1 || flowGeneration < 1 || executionWindowNo < 1)
            throw new IllegalArgumentException("invalid unit Flow supervision");
    }
}
