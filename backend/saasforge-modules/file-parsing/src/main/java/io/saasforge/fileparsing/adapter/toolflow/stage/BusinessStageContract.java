package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;

/** assessQuality/controlled repair/formal match and formal validate remain native mandatory actions. */
public final class BusinessStageContract extends RequiredStageContract {
    public BusinessStageContract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission, FileParseStageProcessor action) {
        super(stage, admission, action);
        if (stage != FileParseStageCode.BUSINESS_MATCH && stage != FileParseStageCode.BUSINESS_VALIDATE)
            throw new IllegalArgumentException("business StageContract requires match or validate");
    }
}
