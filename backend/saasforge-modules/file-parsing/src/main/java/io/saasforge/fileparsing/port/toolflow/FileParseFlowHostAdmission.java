package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;

@FunctionalInterface
public interface FileParseFlowHostAdmission {
    void requireReady(FileParseStageCode stage, FileParseExecutionTarget target, FileParseFlowPlan plan);

    static FileParseFlowHostAdmission rejecting() {
        return (stage, target, plan) -> { throw new IllegalStateException("FLOW_HOST_NOT_READY"); };
    }
}
