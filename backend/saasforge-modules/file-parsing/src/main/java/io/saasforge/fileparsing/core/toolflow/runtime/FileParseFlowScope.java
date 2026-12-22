package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

public record FileParseFlowScope(Long tenantId, Long sourceAppId) {
    public FileParseFlowScope { tenantId = FileParseFlowContracts.positiveId(tenantId); sourceAppId = FileParseFlowContracts.positiveId(sourceAppId); }
    public void requireSame(FileParseFlowScope actual) {
        if (!equals(actual)) throw new IllegalArgumentException("flow scope mismatch");
    }
}
