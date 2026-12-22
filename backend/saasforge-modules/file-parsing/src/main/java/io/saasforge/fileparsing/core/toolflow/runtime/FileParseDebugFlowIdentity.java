package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import java.util.Objects;

/** Shared immutable identity checks; current authority still comes from the owning repository. */
final class FileParseDebugFlowIdentity {
    private FileParseDebugFlowIdentity() { }
    static FileParseFlowOwner.DebugOwner require(FileParseFlowRuntimeRecords.FlowRunSnapshot flow,
            FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item) {
        Objects.requireNonNull(flow); Objects.requireNonNull(run); Objects.requireNonNull(item);
        if (!(flow.owner() instanceof FileParseFlowOwner.DebugOwner owner) || !owner.runId().equals(run.runId())
                || !owner.runCaseId().equals(item.runCaseId()) || !run.scope().equals(item.scope()) || !run.runId().equals(item.runId())
                || !owner.scope().tenantId().equals(run.scope().tenantId()) || !owner.scope().sourceAppId().equals(run.scope().sourceAppId())
                || flow.activeReceiptId()!=null || flow.definition().kind()!=FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT
                || !run.frozenDigest().equals(CanonicalJson.sha256Hex(run.frozenDefinition()))
                || !run.frozenDigest().equals(flow.definition().debugSnapshotDigest()) || flow.ownerGeneration()!=run.generation()
                || !run.asyncJobId().equals(flow.parentJobId())) throw new IllegalStateException("DEBUG_FLOW_OWNER_MISMATCH");
        return owner;
    }
}
