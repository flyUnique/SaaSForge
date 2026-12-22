package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;

public final class FileParseFlowCallIdentity {
    private FileParseFlowCallIdentity() { }
    public static String of(FileParseFlowOwner owner, FileParseFlowNodeLease lease, NativeCallPlan plan) {
        owner.scope().requireSame(lease.node().run().scope());
        return "flow-call:" + Sha256Digests.framed(owner.scope().tenantId().toString(),owner.scope().sourceAppId().toString(),
                owner.kind().name(),owner.ownerId().toString(),owner.slot(),lease.node().run().runId().toString(),lease.node().nodeId().toString(),
                lease.attemptId().toString(),Integer.toString(lease.attemptNo()),lease.authority().toolDigest(),plan.nativeKind(),plan.targetCode(),
                plan.targetVersion(),plan.targetBindingDigest(),plan.inputDigest(),plan.purpose(),Integer.toString(plan.ordinal()));
    }
}
