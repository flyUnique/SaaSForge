package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.util.List;
import java.util.Objects;

/** Scoped historical reads. Live authority is required for execution, not fabricated for final proof verification. */
public interface FileParseFlowProofRepository {
    Snapshot read(FileParseFlowOwner owner, FileParseFlowRunRef run);
    record Snapshot(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.FlowRuntimeSnapshot facts,
            List<FileParseFlowRuntimeRecords.AttemptSnapshot> attempts, List<FileParseFlowRuntimeRecords.DecisionSnapshot> decisions,
            List<FileParseFlowRuntimeRecords.DependencySnapshot> dependencies) {
        public Snapshot {
            Objects.requireNonNull(run); Objects.requireNonNull(facts);
            attempts = List.copyOf(attempts); decisions = List.copyOf(decisions); dependencies = List.copyOf(dependencies);
            if (attempts.size() > 150000 || decisions.size() > 100000 || dependencies.size() > 100000)
                throw new IllegalArgumentException("FLOW_PROOF_FACT_BUDGET");
        }
    }
}
