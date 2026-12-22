package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import java.util.Objects;

/** Actual ready child facts before resource admission/claim. This is neither a Case lease nor a node attempt. */
public record VerifiedDebugFlowPreclaim(FileParseFlowRuntimeRecords.FlowRunSnapshot flowRun,
        FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseDebugRecords.Run debugRun,FileParseDebugRecords.RunCase runCase,
        Long jobId,int jobAttempt,String executionRef) {
    public VerifiedDebugFlowPreclaim {
        var owner=FileParseDebugFlowIdentity.require(flowRun,debugRun,runCase);
        Objects.requireNonNull(node);
        if (!node.scope().equals(owner.scope()) || !node.flowRunId().equals(flowRun.id()) || !Objects.equals(node.currentJobId(),jobId)
                || jobAttempt<1 || !Objects.equals(executionRef,"async-job:"+jobId+"/attempt:"+jobAttempt))
            throw new IllegalStateException("DEBUG_FLOW_PRECLAIM_STALE");
    }
    public FileParseFlowOwner.DebugOwner owner() { return (FileParseFlowOwner.DebugOwner)flowRun.owner(); }
}
