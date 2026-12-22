package io.saasforge.workflow.port.approval;

public interface WorkflowApprovalCandidateResolver {

    WorkflowApprovalCandidateSet resolve(WorkflowApprovalCandidateQuery query);

    static WorkflowApprovalCandidateResolver staticSnapshot() {
        return query -> new WorkflowApprovalCandidateSet(query.snapshotCandidateKeys());
    }
}
