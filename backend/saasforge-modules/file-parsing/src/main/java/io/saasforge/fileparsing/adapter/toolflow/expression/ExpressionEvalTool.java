package io.saasforge.fileparsing.adapter.toolflow.expression;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseExpressionEvaluationTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The input EVAL already ran through the shared compiled adapter and durable evaluation budget. */
public final class ExpressionEvalTool implements FileParseExpressionEvaluationTool {
    private final ExpectedResultType resultType;
    private final FileParseToolDescriptor descriptor;
    public ExpressionEvalTool() {this(ExpectedResultType.BOOLEAN);}
    public ExpressionEvalTool(ExpectedResultType type) {
        resultType=Objects.requireNonNull(type);var json=new JsonMapper();
        JsonNode scalar=switch(type) {
            case BOOLEAN -> json.createObjectNode().put("type","boolean");
            case NUMBER -> json.createObjectNode().put("type","number");
            case STRING -> FileParseToolSchemas.string(ExpressionHardLimits.CODE_MAXIMUM.stringBytes());
        };
        var value=FileParseToolSchemas.object(Map.of("value",scalar),Set.of("value"));
        descriptor=new FileParseToolDescriptor("expression.eval",type==ExpectedResultType.BOOLEAN?"1":"1-"+type.name().toLowerCase(java.util.Locale.ROOT),io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(
                FileParseImplementationDigests.of(ExpressionEvalTool.class,FileParseToolSchemas.class,FileParseExpressionEvaluationTool.class)),
                EnumSet.allOf(FileParseStageCode.class),Set.of(FileParseExecutionTarget.IN_PROCESS),value,FileParseToolSchemas.empty(),value,
                FileParseToolDescriptor.EffectClass.PURE,new FileParseToolDescriptor.ResourceLimits(65536,65536,1,1,1),Set.of(),
                FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.RULE_REPLAY),
                Set.of(),"typed-shared-eval-binding/v1",new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());
    }
    @Override public ExpectedResultType resultType() {return resultType;}
    @Override public FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        if(!(context instanceof FileParseToolExecutionContext.Pure))throw new IllegalArgumentException("FLOW_PURE_EXPRESSION_CONTEXT_REQUIRED");
        var json=new JsonMapper();var value=json.valueToTree(input.values().get("value"));var output=json.createObjectNode();
        switch(resultType) {
            case BOOLEAN -> {if(!value.isBoolean())throw invalid();output.put("value",value.booleanValue());}
            case NUMBER -> {if(!value.isNumber())throw invalid();output.put("value",value.decimalValue());}
            case STRING -> {
                if(!value.isString() || value.stringValue().getBytes(StandardCharsets.UTF_8).length>ExpressionHardLimits.CODE_MAXIMUM.stringBytes())throw invalid();
                output.put("value",value.stringValue());
            }
        }
        return FileParseToolResult.success(output);
    }
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_EXPRESSION_RESULT_TYPE_INVALID");}
}
