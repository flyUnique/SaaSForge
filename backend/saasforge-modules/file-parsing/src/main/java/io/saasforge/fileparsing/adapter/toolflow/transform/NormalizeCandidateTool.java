package io.saasforge.fileparsing.adapter.toolflow.transform;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.node.ObjectNode;

/** Atomic value normalization. The owning NORMALIZE Stage remains governed by its ordinary receipt chain. */
public final class NormalizeCandidateTool implements FileParseTool {
    private final FileParseToolDescriptor descriptor;
    public NormalizeCandidateTool() {
        var frame=FileParseToolSchemas.object(Map.of("projection",FileParseProjectionFrameSchema.projection()),Set.of("projection"));
        descriptor=new FileParseToolDescriptor("candidate.normalize","1",io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(FileParseImplementationDigests.of(NormalizeCandidateTool.class,
                FileParseBuiltinNormalization.class,FileParseProjectionFrameSchema.class,FileParseToolSchemas.class,FileParseFlowPortSchema.class)),
                Set.of(FileParseStageCode.NORMALIZE),Set.of(FileParseExecutionTarget.IN_PROCESS),frame,FileParseToolSchemas.empty(),frame,
                FileParseToolDescriptor.EffectClass.PURE,FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,
                Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.RULE_REPLAY),Set.of(),"native-normalization-frame/v1",
                new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());
    }
    @Override public FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        if(!(context instanceof FileParseToolExecutionContext.Pure))throw new IllegalArgumentException("FLOW_PURE_NORMALIZATION_REQUIRED");
        var json=JsonContractSupport.strictMapper();var value=json.valueToTree(input.values());
        new FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(value);
        new FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(json.valueToTree(input.parameters()));
        FileParseProjectionFrameSchema.requireSourceOwnership(value.path("projection"));
        var result=(ObjectNode)value.deepCopy();
        for(var candidate:result.path("projection").path("candidates"))
            ((ObjectNode)candidate).set("value",FileParseBuiltinNormalization.normalize(candidate.path("value")));
        new FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result);return FileParseToolResult.success(result);
    }
}
