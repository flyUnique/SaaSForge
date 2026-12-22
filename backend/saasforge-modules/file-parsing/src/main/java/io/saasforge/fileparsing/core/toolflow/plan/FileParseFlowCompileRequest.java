package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;

import java.util.Objects;

public record FileParseFlowCompileRequest(FileParseFlowDefinition definition, FileParseStageCode stageCode,
        FileParseFlowPortSchema inputSchema, ExpressionScopeKey scope, String resourceId, long resourceVersion,
        FileParseFlowLimits limits, Mode mode) {
    public enum Mode { VALIDATE, PUBLISH }
    public FileParseFlowCompileRequest {
        Objects.requireNonNull(definition); Objects.requireNonNull(stageCode); Objects.requireNonNull(inputSchema);
        Objects.requireNonNull(scope); Objects.requireNonNull(limits); Objects.requireNonNull(mode);
        resourceId = FileParseFlowContracts.text(resourceId, "profile content identity");
        if (resourceVersion < 1 || scope instanceof ExpressionScopeKey.Global) {
            throw new IllegalArgumentException("flow compilation requires an actual App content identity");
        }
    }
}
