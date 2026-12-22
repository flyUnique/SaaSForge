package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import java.time.Instant;
import java.util.Objects;

/** A suspended child graph is an execution result, separate from recognition failure. */
public sealed interface FileParseUnitExecutionResult {
    record Complete(FileParseProcessorResult result) implements FileParseUnitExecutionResult {
        public Complete {
            Objects.requireNonNull(result);
            if (result.outcome() != FileParseStageOutcome.SUCCEEDED) throw new IllegalArgumentException("unit completion requires success");
        }
    }
    record Pending(FileParseFlowRunRef flow, Instant nextRunAt, String reason) implements FileParseUnitExecutionResult {
        public Pending {
            Objects.requireNonNull(flow); Objects.requireNonNull(nextRunAt);
            if (reason == null || !reason.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("invalid unit wait reason");
        }
    }
    record Failure(RuntimeException cause) implements FileParseUnitExecutionResult {
        public Failure { Objects.requireNonNull(cause); }
    }
}
