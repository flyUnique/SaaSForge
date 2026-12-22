package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Objects;

/** Restored from the actual persisted production owner; never inferred from Tool result JSON. */
public record FileParseFlowPublicationContext(FileParseExecutionScope scope,Long receiptId,long ownerGeneration,String executionRef) {
    public FileParseFlowPublicationContext {
        Objects.requireNonNull(scope);receiptId=FileParseFlowContracts.positiveId(receiptId);
        executionRef=FileParseFlowContracts.text(executionRef,"publication execution source");
        if(ownerGeneration<0)throw new IllegalArgumentException("invalid publication generation");
    }
}
