package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;

public final class CandidateStageContract extends RequiredStageContract {
    public CandidateStageContract(FileParseFlowStageAdmissionPort admission, FileParseStageProcessor action) {
        super(FileParseStageCode.BUILD_CANDIDATE, admission, action);
    }
}
