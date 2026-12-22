package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseExpressionEvalToolTest {
    private static String body(String version,String binding) {
        return "{\"type\":\"TOOL\",\"id\":\"evaluate\",\"tool\":{\"code\":\"expression.eval\",\"version\":\""+version+"\"},\"inputs\":{\"value\":"+binding+"},\"parameters\":{},\"retry\":{\"maxAttempts\":1}}";
    }
    @Test void anEvalToolCannotBypassTheSharedAdapterWithAnUnqualifiedConstant() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var compiler=new FileParseFlowCompiler(new FileParseToolRegistry(List.of(new ExpressionEvalTool())),engine.expressions);
            assertThatThrownBy(() -> compiler.compile(FileParseToolFlowTestRuntime.request(body("1","{\"type\":\"CONSTANT\",\"value\":true}"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(engine.evaluations).hasValue(0);
        }
    }
    @Test void booleanEvaluationUsesThePublishedSharedExpressionPlanOnce() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var tool=new ExpressionEvalTool();var compiler=new FileParseFlowCompiler(new FileParseToolRegistry(List.of(tool)),engine.expressions);
            String eval="{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"true\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}}";
            var flow=compiler.compile(FileParseToolFlowTestRuntime.request(body("1",eval)));var result=engine.expressions.evaluate(flow.expressions().values().iterator().next(),Map.of());
            assertThat(tool.execute(new FileParseToolInput(Map.of("value",result.value()),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()).value().path("value").booleanValue()).isTrue();
            assertThat(engine.evaluations).hasValue(1);
            assertThatThrownBy(() -> tool.execute(new FileParseToolInput(Map.of("value","true"),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void explicitScalarToolVersionsUseRealBigDecimalAndStringFromAnExtensionProvider() {
        try(var engine=new FileParseToolFlowTestRuntime(List.of(new FileParseFlowScalarProvider()))) {
            for(var type:List.of(ExpectedResultType.NUMBER,ExpectedResultType.STRING)) {
                var tool=new ExpressionEvalTool(type);var compiler=new FileParseFlowCompiler(new FileParseToolRegistry(List.of(tool)),engine.expressions);
                String source=type==ExpectedResultType.NUMBER?"12.50":"value";
                String eval="{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"TEST_LITERAL\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"LITERAL_V1\",\"source\":\""+source+"\"},\"resultType\":\""+type+"\",\"inputs\":{}}";
                var plan=compiler.compile(FileParseToolFlowTestRuntime.request(body(tool.descriptor().version(),eval))).expressions().values().iterator().next();
                var evaluated=engine.expressions.evaluate(plan,Map.of());var output=tool.execute(new FileParseToolInput(Map.of("value",evaluated.value()),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()).value().path("value");
                if(type==ExpectedResultType.NUMBER) {assertThat(evaluated.value()).isInstanceOf(BigDecimal.class);assertThat(output.decimalValue()).isEqualByComparingTo("12.50");}
                else assertThat(output.stringValue()).isEqualTo("value");
            }
        }
    }
}
