package io.saasforge.fileparsing.core.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Persistable original coordinates and output metadata; no transport URL, header, token or artificial native ID. */
public record FileParseRemoteToolSourceSnapshot(Coordinates coordinates,NativeCallPlan plan,
        List<FileParseRemoteToolSourcePort.Reservation> reservations,Instant issuedAt) {
    public FileParseRemoteToolSourceSnapshot {
        Objects.requireNonNull(coordinates); Objects.requireNonNull(plan); issuedAt=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(issuedAt)); reservations=List.copyOf(reservations);
        if(reservations.size()>256 || !plan.deadline().isAfter(issuedAt)) throw new IllegalArgumentException("REMOTE_TOOL_SOURCE_SNAPSHOT_INVALID");
    }
    public record Coordinates(FileParseFlowOwner owner,Long flowRunId,Long nodeId,Long attemptId,int nodeAttempt,
            long ownerGeneration,long flowGeneration,Long parentJobId,Long jobId,int jobAttempt,int executionWindowNo,
            Long stageReceiptId,Long rootSupervisionGeneration,Integer rootSupervisionAttempt,String toolCode,String toolVersion,String toolDigest) { }
    public static FileParseRemoteToolSourceSnapshot from(FileParseFlowRuntimeRecords.FlowRunSnapshot run,
            FileParseFlowRuntimeRecords.NodeSnapshot node,FileParseFlowNodeLease lease,String toolCode,String toolVersion,
            NativeCallPlan plan,List<FileParseRemoteToolSourcePort.Reservation> reservations,Instant issuedAt) {
        if(!run.id().equals(lease.node().run().runId()) || !node.id().equals(lease.node().nodeId()) || !run.owner().scope().equals(lease.node().run().scope())
                || !plan.inputDigest().equals(lease.authority().inputDigest()) || plan.deadline().isAfter(lease.authority().leaseUntil()))
            throw new IllegalArgumentException("REMOTE_TOOL_SOURCE_SNAPSHOT_INVALID");
        var a=lease.authority();
        return new FileParseRemoteToolSourceSnapshot(new Coordinates(run.owner(),run.id(),node.id(),lease.attemptId(),lease.attemptNo(),
                a.ownerGeneration(),a.flowGeneration(),a.parentJobId(),a.childJobId(),a.childJobAttempt(),a.executionWindowNo(),run.activeReceiptId(),
                a.supervisionGeneration(),a.supervisionAttempt(),toolCode,toolVersion,a.toolDigest()),plan,reservations,issuedAt);
    }
    /** New native preparation only: an allocator cannot replace the actual owner, plan or execution coordinates. */
    public FileParseRemoteToolSourceSnapshot reserveOutputs(java.util.function.Function<FileParseRemoteToolSourceSnapshot,
            List<FileParseRemoteToolSourcePort.Reservation>> allocator) {
        var reserved=List.copyOf(Objects.requireNonNull(allocator).apply(this));
        require(reservations.isEmpty() || reservations.equals(reserved));
        return new FileParseRemoteToolSourceSnapshot(coordinates,plan,reserved,issuedAt);
    }
    /** Current invocation coordinates must come from its actual physical lease. Reading older facts never changes them. */
    public void requireLease(FileParseFlowNodeLease lease) {
        var c=coordinates;var a=lease.authority();
        require(c.owner().scope().equals(lease.node().run().scope()) && c.flowRunId().equals(lease.node().run().runId())
                && c.nodeId().equals(lease.node().nodeId()) && c.attemptId().equals(lease.attemptId()) && c.nodeAttempt()==lease.attemptNo()
                && c.ownerGeneration()==a.ownerGeneration() && c.flowGeneration()==a.flowGeneration() && c.parentJobId().equals(a.parentJobId())
                && c.jobId().equals(a.childJobId()) && c.jobAttempt()==a.childJobAttempt() && c.executionWindowNo()==a.executionWindowNo()
                && Objects.equals(c.rootSupervisionGeneration(),a.supervisionGeneration()) && Objects.equals(c.rootSupervisionAttempt(),a.supervisionAttempt())
                && c.toolDigest().equals(a.toolDigest()) && plan.inputDigest().equals(a.inputDigest()) && !plan.deadline().isAfter(a.leaseUntil()));
    }
    /** Used only by read/verify; the shared native repository owns the actual original-attempt REUSE receipt. */
    public void requireReadableBy(FileParseRemoteToolSourceSnapshot current,FileParseFlowNodeLease lease,NativeCallPlan original) {
        current.requireLease(lease);
        var c=coordinates;var n=current.coordinates();var requested=current.plan();
        require(plan.equals(original) && c.owner().equals(n.owner()) && c.flowRunId().equals(n.flowRunId()) && c.nodeId().equals(n.nodeId())
                && c.toolCode().equals(n.toolCode()) && c.toolVersion().equals(n.toolVersion()) && c.toolDigest().equals(n.toolDigest())
                && c.nodeAttempt()<=n.nodeAttempt() && (c.nodeAttempt()<n.nodeAttempt() || c.equals(n))
                && plan.nativeKind().equals(requested.nativeKind()) && plan.targetCode().equals(requested.targetCode())
                && plan.targetVersion().equals(requested.targetVersion()) && plan.targetBindingDigest().equals(requested.targetBindingDigest())
                && plan.inputDigest().equals(requested.inputDigest()) && plan.purpose().equals(requested.purpose()) && plan.ordinal()==requested.ordinal());
    }
    public void requireOriginal(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate candidate,
            io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation preparation,
            String originalIdentity,String executionReference) {
        var c=coordinates;var a=candidate.attempt();var reference=preparation.reference();
        require(plan.equals(preparation.plan()) && originalIdentity.equals(preparation.callIdentity()) && c.owner().equals(candidate.run().owner())
                && c.flowRunId().equals(candidate.run().id()) && c.flowRunId().equals(a.flowRunId()) && c.nodeId().equals(candidate.node().id())
                && c.nodeId().equals(a.nodeId()) && c.attemptId().equals(a.id()) && c.nodeAttempt()==a.attemptNo()
                && c.ownerGeneration()==a.ownerGeneration() && c.flowGeneration()==a.flowGeneration() && c.parentJobId().equals(a.parentJobId())
                && c.jobId().equals(a.jobId()) && c.jobAttempt()==a.jobAttempt() && c.executionWindowNo()==a.executionWindowNo()
                && Objects.equals(c.stageReceiptId(),a.stageReceiptId()) && Objects.equals(c.rootSupervisionGeneration(),a.rootSupervisionGeneration())
                && Objects.equals(c.rootSupervisionAttempt(),a.rootSupervisionAttempt()) && c.toolDigest().equals(a.toolDigest())
                && plan.inputDigest().equals(a.inputDigest()) && !plan.deadline().isAfter(a.leaseUntil()) && !issuedAt.isBefore(a.startedAt())
                && executionReference.equals(a.executionRef()) && reference.kind().equals(plan.nativeKind()) && reference.slot().equals(plan.slot())
                && reference.targetBindingDigest().equals(plan.targetBindingDigest()));
    }
    private static void require(boolean allowed) {
        if(!allowed)throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
    }
    public FileParseToolInvocation.Identity identity(String invocationCode,FileParseFlowRuntimeRecords.NativeReference reference) {
        var c=coordinates;
        return new FileParseToolInvocation.Identity(invocationCode,c.owner(),c.flowRunId(),c.nodeId(),c.attemptId(),c.nodeAttempt(),
                c.ownerGeneration(),c.flowGeneration(),c.parentJobId(),c.jobId(),c.jobAttempt(),c.executionWindowNo(),c.stageReceiptId(),
                c.rootSupervisionGeneration(),c.rootSupervisionAttempt(),c.toolCode(),c.toolVersion(),c.toolDigest(),plan.inputDigest(),reference,issuedAt,plan.deadline());
    }
}
