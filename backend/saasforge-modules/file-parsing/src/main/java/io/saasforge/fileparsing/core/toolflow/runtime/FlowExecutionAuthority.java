package io.saasforge.fileparsing.core.toolflow.runtime;

public record FlowExecutionAuthority(long ownerGeneration, long flowGeneration, Long parentJobId, int executionWindowNo,
        java.time.Instant deadline, Long childJobId, int childJobAttempt, Long supervisionGeneration, Integer supervisionAttempt,
        String inputDigest, String toolDigest, java.time.Instant leaseUntil) {
    public FlowExecutionAuthority {
        parentJobId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(parentJobId);
        childJobId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(childJobId);
        inputDigest=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(inputDigest);
        toolDigest=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.digest(toolDigest);
        deadline=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline);
        leaseUntil=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(leaseUntil);
        if(ownerGeneration<0 || flowGeneration<1 || executionWindowNo<1 || childJobAttempt<1 || leaseUntil.isAfter(deadline)
                || (supervisionGeneration==null)!=(supervisionAttempt==null)
                || supervisionGeneration!=null && (supervisionGeneration<0 || supervisionAttempt<1)) throw new IllegalArgumentException("invalid node execution authority");
    }
}
