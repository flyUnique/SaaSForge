package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import java.util.List;
import java.util.Objects;

/** A wait may supervise several genuine UNIT flows without manufacturing a STAGE owner. */
public record FileParseFlowOpenReceipt(FileParseStageReceiptSnapshot receipt,List<FileParseFlowRunRef> flows) {
    public FileParseFlowOpenReceipt {
        Objects.requireNonNull(receipt);flows=List.copyOf(flows);
        if(flows.isEmpty() || receipt.executionTarget()!=FileParseExecutionTarget.IN_PROCESS
                || receipt.status()!=FileParseStageReceiptStatus.PREPARED && receipt.status()!=FileParseStageReceiptStatus.WAITING_NODES
                || flows.stream().anyMatch(ref -> !ref.scope().tenantId().equals(receipt.tenantId()) || !ref.scope().sourceAppId().equals(receipt.sourceAppId())))
            throw new IllegalArgumentException("open receipt lacks actual scoped Flow owners");
    }
}
