package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.List;

/** Owning native database metadata only. Implementations cannot dispatch, read File bytes, or confirm quota permits. */
public interface FileParseFlowProofMetadataPort {
    /** Qualification is explicit; an override does not silently claim every owner protocol. */
    default boolean supports(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind kind) { return false; }
    record Registration(java.util.Set<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Kind> owners,
            FileParseFlowProofMetadataPort source) {
        public Registration {
            owners = java.util.Set.copyOf(owners);
            if (owners.isEmpty()) throw new IllegalArgumentException("FLOW_OWNER_PROOF_REGISTRATION_EMPTY");
            java.util.Objects.requireNonNull(source);
        }
    }
    void verifyOwner(FileParseFlowRuntimeRecords.FlowRunSnapshot run);
    /** Checks exact source geometry/RAW/publication/target pins and every dispatch/REUSE slot against its owning ledger. */
    Session open(FileParseFlowProofRepository.Snapshot snapshot, FileParseFlowPlan plan);
    interface Session {
        /** Closed historical source proof; ordinary native dispatch verification cannot authorize a Debug cross-Run receipt. */
        default List<FileParseFlowProof.Dependency> verifySourceReuse(FileParseFlowRuntimeRecords.DecisionSnapshot receipt) {
            throw new UnsupportedOperationException("FLOW_SOURCE_REUSE_PROOF_UNAVAILABLE");
        }
        Invocation verifyInvocation(FileParseFlowRuntimeRecords.NodeSnapshot node, FileParseFlowRuntimeRecords.AttemptSnapshot attempt,
                FileParseToolInput declaredInput, FileParseToolResult acceptedResult);
    }
    record Invocation(FileParseToolInput input, List<FileParseFlowProof.Dependency> dependencies) {
        public Invocation { java.util.Objects.requireNonNull(input); dependencies = List.copyOf(dependencies); }
    }
}
