package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** Reserve under the actual quality owner/request lock before work; includes the current owner fence check. */
@FunctionalInterface
public interface FileParseFlowPureReplayBudget {
    void reserve(VerifiedQualitySelection selection, FileParseFlowRuntimeRecords.Budget delta);
}
