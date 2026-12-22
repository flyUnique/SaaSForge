package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import java.util.Objects;

/** Actual Golden child authority. Source production references never become execution owners. */
public record VerifiedDebugFlowOwner(FileParseFlowNodeLease lease, FileParseFlowRuntimeRecords.FlowRunSnapshot flowRun,
        FileParseDebugRecords.Run debugRun, FileParseDebugRecords.RunCase runCase) {
    public VerifiedDebugFlowOwner {
        Objects.requireNonNull(lease); Objects.requireNonNull(flowRun); Objects.requireNonNull(debugRun); Objects.requireNonNull(runCase);
        var owner=FileParseDebugFlowIdentity.require(flowRun,debugRun,runCase);
        if (!flowRun.id().equals(lease.node().run().runId()) || !owner.scope().equals(lease.node().run().scope())
                || debugRun.generation()!=lease.authority().ownerGeneration()
                || !Objects.equals(lease.authority().supervisionGeneration(),debugRun.generation())
                || !Objects.equals(lease.authority().supervisionAttempt(),runCase.attempt()))
            throw new IllegalStateException("DEBUG_FLOW_OWNER_MISMATCH");
    }
    public FileParseFlowOwner.DebugOwner owner() { return (FileParseFlowOwner.DebugOwner)flowRun.owner(); }
}
