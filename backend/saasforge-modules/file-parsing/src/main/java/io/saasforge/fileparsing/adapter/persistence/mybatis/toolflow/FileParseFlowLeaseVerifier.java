package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Native submission and result acceptance share the same actual lease identity. */
final class FileParseFlowLeaseVerifier {
    private FileParseFlowLeaseVerifier() { }
    record Locked(FileParseFlowRunEntity run,FileParseFlowNodeEntity node,FileParseFlowAttemptEntity attempt) { }
    static Locked lockCurrent(FileParseFlowPersistenceSupport s,FileParseFlowNodeLease lease) {
        var run=s.lock(lease.node().run());
        require(s.live(run,lease.authority(),s.clock.instant()),"FLOW_STALE_AUTHORITY");
        var scope=lease.node().run().scope();
        s.row("file_parse_flow_node","id",lease.node().nodeId(),scope,true);
        s.row("file_parse_flow_attempt","id",lease.attemptId(),scope,true);
        var node=s.nodes.scoped(scope,lease.node().nodeId()); var attempt=s.attempts.scoped(scope,lease.attemptId());
        require(matches(lease,run,node,attempt),"FLOW_STALE_AUTHORITY");
        return new Locked(run,node,attempt);
    }
    static boolean matches(FileParseFlowNodeLease lease,FileParseFlowRunEntity run,FileParseFlowNodeEntity node,FileParseFlowAttemptEntity attempt) {
        var a=lease.authority();
        return run!=null && node!=null && attempt!=null && attempt.flowRunId.equals(run.id) && node.flowRunId.equals(run.id)
                && attempt.nodeId.equals(node.id) && node.currentAttempt==lease.attemptNo() && attempt.attemptNo==lease.attemptNo()
                && attempt.leaseToken.equals(lease.leaseToken()) && attempt.executionRef.equals(lease.executionRef())
                && attempt.jobId.equals(a.childJobId()) && attempt.jobAttempt==a.childJobAttempt() && Objects.equals(node.currentJobId,attempt.jobId)
                && attempt.ownerGeneration==a.ownerGeneration() && attempt.flowGeneration==a.flowGeneration()
                && attempt.parentJobId.equals(a.parentJobId()) && attempt.executionWindowNo==a.executionWindowNo()
                && attempt.deadline.equals(a.deadline()) && attempt.leaseUntil.equals(a.leaseUntil())
                && attempt.inputDigest.equals(a.inputDigest()) && attempt.toolDigest.equals(a.toolDigest())
                && (!"PRODUCTION_UNIT".equals(attempt.ownerKind) || Objects.equals(attempt.rootSupervisionGeneration,a.supervisionGeneration())
                    && Objects.equals(attempt.rootSupervisionAttempt,a.supervisionAttempt()));
    }
}
