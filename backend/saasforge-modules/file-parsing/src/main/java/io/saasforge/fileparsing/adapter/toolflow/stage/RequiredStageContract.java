package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import java.util.Objects;

/** Read-only auxiliary preparation precedes the unchanged mandatory native action exactly once. */
abstract class RequiredStageContract extends AbstractStageContract {
    private final FileParseStageProcessor action;
    RequiredStageContract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission, FileParseStageProcessor action) {
        super(stage, admission); this.action = Objects.requireNonNull(action);
        if (action.stageCode() != stage || io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts
                .isHost(stage, action.processorCode(), action.processorVersion()))
            throw new IllegalArgumentException("FLOW_MANDATORY_ACTION_MISMATCH");
    }
    @Override void validateConfiguration(FileParseProcessorContext context) {
        var nativeContext = nativeContext(context);
        requireGroups(nativeContext);
        var schema = action.descriptor().safeParameterSchema();
        if (schema.path("additionalProperties").asBoolean(true)) {
            var allowed = switch (stageCode()) {
                case INPUT_VALIDATE -> java.util.Set.of("maxBytesByContentType");
                case ROUTE -> java.util.Set.of("routes");
                case BUSINESS_MATCH -> java.util.Set.of("repair");
                default -> java.util.Set.<String>of();
            };
            if (!allowed.containsAll(nativeContext.safeParameters().keySet()))
                throw new IllegalArgumentException("FLOW_STAGE_CONTRACT_PARAMETERS_INVALID");
        }
        if (!com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(schema)
                .validate(io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(nativeContext.safeParameters())).isEmpty())
            throw new IllegalArgumentException("FLOW_STAGE_CONTRACT_PARAMETERS_INVALID");
    }
    @Override public final FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        var prepared = auxiliary(context, output);
        requireGroups(prepared);
        return action.execute(prepared);
    }
    private void requireGroups(FileParseProcessorContext context) {
        if (stageCode() != FileParseStageCode.INITIALIZE && stageCode() != FileParseStageCode.ROUTE) return;
        var groups = context.requireWorkspace().groups();
        if (groups.isEmpty() || groups.stream().anyMatch(group -> group.state()
                != io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED))
            throw new IllegalArgumentException("FLOW_GROUP_ADMISSION_REQUIRED");
    }
}
