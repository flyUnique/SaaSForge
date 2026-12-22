package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import java.util.Set;

/** Deterministic observation of a server-frozen page; it never opens or recognizes the document. */
public final class DocumentInspectPageTool implements FileParseTool {
    private final FileParseToolDescriptor descriptor=new FileParseToolDescriptor("document.inspect-page","1",io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(
            FileParseImplementationDigests.of(DocumentInspectPageTool.class,FileParseExtractionToolSchemas.class,FileParseToolSchemas.class)),
            Set.of(FileParseStageCode.EXTRACT),Set.of(FileParseExecutionTarget.IN_PROCESS),FileParseExtractionToolSchemas.input(),FileParseToolSchemas.empty(),
            FileParseToolSchemas.object(Map.of("nativeTextLength",FileParseToolSchemas.integer(0,67108864)),Set.of("nativeTextLength")),
            FileParseToolDescriptor.EffectClass.PURE,new FileParseToolDescriptor.ResourceLimits(20971520,128,1,1,1),Set.of(),FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,
            Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.RULE_REPLAY),Set.of(),"frozen-page-observation/v1",new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());
    @Override public FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        var page=new JsonMapper().valueToTree(input.values().get("page"));var length=page.path("nativeTextLength");
        if(!length.isIntegralNumber() || !length.canConvertToInt() || length.intValue()<0 || length.intValue()>67108864)
            throw new IllegalArgumentException("FLOW_NATIVE_TEXT_OBSERVATION_INVALID");
        return FileParseToolResult.success(new JsonMapper().createObjectNode().put("nativeTextLength",length.intValue()));
    }
}
