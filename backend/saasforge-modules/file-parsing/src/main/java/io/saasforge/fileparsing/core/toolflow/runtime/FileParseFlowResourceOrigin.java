package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Objects;

/** Actual child execution before its logical attempt claim; no coordinating tick is substituted for it. */
public record FileParseFlowResourceOrigin(FileParseFlowOwner owner,FileParseFlowRunRef run,Long nodeId,Long childJobId,int childJobAttempt) {
    public FileParseFlowResourceOrigin {
        Objects.requireNonNull(owner);Objects.requireNonNull(run);owner.scope().requireSame(run.scope());
        nodeId=FileParseFlowContracts.positiveId(nodeId);childJobId=FileParseFlowContracts.positiveId(childJobId);
        if (childJobAttempt<1) throw new IllegalArgumentException("actual child attempt is required");
    }
    public Long requestId() {
        return switch (owner) {
            case FileParseFlowOwner.StageOwner stage -> stage.requestId();
            case FileParseFlowOwner.UnitOwner unit -> unit.requestId();
            case FileParseFlowOwner.DebugOwner ignored -> null;
        };
    }
    public Long resourceOwnerId() { return owner instanceof FileParseFlowOwner.DebugOwner debug ? debug.runId() : requestId(); }
}
