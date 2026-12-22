package io.saasforge.fileparsing.core.toolflow.runtime;

public record FileParseFlowNodeLease(FlowNodeRef node, Long attemptId, int attemptNo, FlowExecutionAuthority authority,
        String leaseToken, String executionRef) {
    public FileParseFlowNodeLease {
        java.util.Objects.requireNonNull(node); java.util.Objects.requireNonNull(authority);
        attemptId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(attemptId);
        if(attemptNo<1 || attemptNo>3) throw new IllegalArgumentException("invalid node attempt");
        leaseToken=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(leaseToken,"node lease token");
        executionRef=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(executionRef,"attempt execution origin");
    }
}
