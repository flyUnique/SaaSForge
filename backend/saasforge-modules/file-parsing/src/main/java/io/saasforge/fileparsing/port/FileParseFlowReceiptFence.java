package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Objects;

/** Original logical receipt plus the actual current coordinating Job attempt. */
public record FileParseFlowReceiptFence(FileParseStageReceiptSnapshot receipt,int coordinatingJobAttempt) {
    public FileParseFlowReceiptFence {
        Objects.requireNonNull(receipt);FileParseFlowContracts.positiveId(receipt.receiptId());FileParseFlowContracts.positiveId(receipt.tenantId());
        FileParseFlowContracts.positiveId(receipt.sourceAppId());FileParseFlowContracts.positiveId(receipt.requestId());FileParseFlowContracts.positiveId(receipt.asyncJobId());
        if(coordinatingJobAttempt<1 || receipt.executionTarget()!=FileParseExecutionTarget.IN_PROCESS)throw new IllegalArgumentException("invalid native Flow receipt fence");
    }
}
