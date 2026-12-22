package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;

/** A completion is returned only after durable execution and independent source proof verification. */
@FunctionalInterface
public interface FileParseFlowStageExecutionPort {
    Completion execute(FileParseFlowStageInvocation invocation);
    record Completion(FileParseFlowProof proof, FileParseToolResult output) {
        public Completion {
            java.util.Objects.requireNonNull(proof); java.util.Objects.requireNonNull(output);
            if (output.failure() != null) throw new IllegalArgumentException("FLOW_STAGE_REQUIRES_VERIFIED_SUCCESS");
        }
    }
}
