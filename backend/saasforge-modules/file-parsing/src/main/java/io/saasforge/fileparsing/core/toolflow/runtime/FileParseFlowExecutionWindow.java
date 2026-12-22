package io.saasforge.fileparsing.core.toolflow.runtime;

public record FileParseFlowExecutionWindow(long ownerGeneration, Long parentJobId, Long activeReceiptId,
        int number, java.time.Instant deadline, Long supervisionGeneration, Integer supervisionAttempt, String executionRef) {
    public FileParseFlowExecutionWindow {
        parentJobId=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(parentJobId);
        if(activeReceiptId!=null) io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(activeReceiptId);
        if(ownerGeneration<0 || number<1 || (supervisionGeneration==null)!=(supervisionAttempt==null)
                || supervisionGeneration!=null && (supervisionGeneration<0 || supervisionAttempt<1)) throw new IllegalArgumentException("invalid flow supervision");
        deadline=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline);
        executionRef=io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.text(executionRef,"execution origin");
    }
}
