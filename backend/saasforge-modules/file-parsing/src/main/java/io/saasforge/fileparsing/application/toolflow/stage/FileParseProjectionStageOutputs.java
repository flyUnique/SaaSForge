package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.Map;

/** Group contract output remains technical; the native coordinator performs final candidate/evidence acceptance. */
public final class FileParseProjectionStageOutputs implements FileParseFlowStageOutputPort {
    private final FileParseStageCode stage;
    private final io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema schema;
    public FileParseProjectionStageOutputs(FileParseStageCode stage, FileParseFlowStageSchemas schemas) {
        this.stage = java.util.Objects.requireNonNull(stage); schema = schemas.require(stage).output();
    }
    @Override public FileParseProcessorResult accept(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        if (!(proof.owner() instanceof FileParseFlowOwner.StageOwner owner) || owner.projectionGroupId() == null
                || context.stageCode() != stage || owner.owningStage() != stage || !context.tenantId().equals(owner.scope().tenantId())
                || !context.sourceAppId().equals(owner.scope().sourceAppId()) || !context.requestId().equals(owner.requestId())
                || output.failure() != null || !owner.projectionGroupId().toString().equals(output.value().at("/projection/source/groupId").asString()))
            throw new IllegalArgumentException("FLOW_GROUP_STAGE_OUTPUT_INVALID");
        schema.validateValue(output.value());
        return FileParseProcessorResult.success(Map.of("projection", output.value().path("projection")));
    }
}
