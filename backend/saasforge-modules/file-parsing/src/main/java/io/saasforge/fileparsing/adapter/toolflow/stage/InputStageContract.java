package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;

public final class InputStageContract extends RequiredStageContract {
    public InputStageContract(FileParseFlowStageAdmissionPort admission, FileParseStageProcessor action) {
        super(FileParseStageCode.INPUT_VALIDATE, admission, action);
    }
}
