package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.error.ExpressionException;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.request;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.sequence;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowExpressionAdapterTest {
    @Test void usesTheSharedTypedEvaluatorAndKeepsRealAppIdentityInThePlan() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var flow = support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"), node("decide", "decide",
                    "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))));
            var plan = flow.expressions().values().iterator().next();
            assertThat(plan.nativeIdentity().scope()).isEqualTo(io.saasforge.expression.model.ExpressionScopeKey.app(21L));
            assertThat(plan.nativeIdentity().resourceNamespace()).isEqualTo("file-parse-profile");
            var result = support.expressions.evaluate(plan, Map.of("nativeTextLength", new BigDecimal("80")));
            assertThat(result.value()).isEqualTo(true);
            assertThat(result.receipt().outcome()).isEqualTo("SUCCESS");
            assertThat(result.inputDigest()).hasSize(64);
            assertThat(support.evaluations).hasValue(1);
        }
    }
    @Test void invalidExpressionInputsDoNotBecomeFalseOrReachTheProvider() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var flow = support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"), node("decide", "decide",
                    "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))));
            var plan = flow.expressions().values().iterator().next();
            assertThatThrownBy(() -> support.expressions.evaluate(plan, Map.of("nativeTextLength", "eighty"))).isInstanceOf(ExpressionException.class);
            assertThatThrownBy(() -> support.expressions.evaluate(plan, Map.of())).isInstanceOf(ExpressionException.class);
            assertThat(support.evaluations).hasValue(0);
        }
    }
    @Test void forbiddenFunctionsAndUnsupportedScalarResultsFailCompilation() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            for (String eval : new String[]{FileParseToolFlowTestRuntime.EVAL.replace("input.nativeTextLength >= 80", "now() > 0"),
                    FileParseToolFlowTestRuntime.EVAL.replace("\"BOOLEAN\"", "\"NUMBER\"")}) {
                assertThatThrownBy(() -> support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"), node("decide", "decide", "{\"accepted\":" + eval + "}")))))
                        .isInstanceOf(RuntimeException.class);
            }
        }
    }
    @Test void scalarExtensionsReturnActualBigDecimalAndStringThroughTheFlowAdapter() {
        try (var support = new FileParseToolFlowTestRuntime(java.util.List.of(new FileParseFlowScalarProvider()))) {
            for (var type : java.util.List.of(io.saasforge.expression.model.ExpectedResultType.NUMBER, io.saasforge.expression.model.ExpectedResultType.STRING)) {
                String source = type == io.saasforge.expression.model.ExpectedResultType.NUMBER ? "12.50" : "value";
                var definition = new io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition(
                        new io.saasforge.expression.model.ExpressionDefinition("TEST_LITERAL", "1", "LITERAL_V1", source), type, Map.of());
                var identity = new io.saasforge.expression.model.ExpressionPlanIdentity(io.saasforge.expression.model.ExpressionScopeKey.app(22L),
                        "file-parse-profile", "scalar-test", 1L, "literal", "inputs/value");
                var plan = support.expressions.compile(definition, Map.of(), identity, io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.VALIDATE);
                var result = support.expressions.evaluate(plan, Map.of());
                assertThat(result.value()).isEqualTo(type == io.saasforge.expression.model.ExpectedResultType.NUMBER ? new BigDecimal("12.50") : "value");
                assertThat(result.resultType()).isEqualTo(type);
            }
        }
    }
    @Test void expressionWhitespaceIsCanonicalizedByTheSharedProvider() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var eval = FileParseToolFlowTestRuntime.EVAL.replace("input.nativeTextLength >= 80", "  input.nativeTextLength >= 80  ");
            var flow = support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"), node("decide", "decide", "{\"accepted\":" + eval + "}"))));
            assertThat(flow.expressions().values().iterator().next().expression().definition().source()).isEqualTo("input.nativeTextLength >= 80");
        }
    }
    @Test void durableScalarReceiptsKeepDeclaredTypesAfterCanonicalJsonbNormalization() {
        try(var support=new FileParseToolFlowTestRuntime(java.util.List.of(new FileParseFlowScalarProvider()))) {
            for(var type:java.util.List.of(io.saasforge.expression.model.ExpectedResultType.NUMBER,io.saasforge.expression.model.ExpectedResultType.STRING)) {
                var definition=new io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition(
                        new io.saasforge.expression.model.ExpressionDefinition("TEST_LITERAL","1","LITERAL_V1",type==io.saasforge.expression.model.ExpectedResultType.NUMBER?"1.00":"1"),type,Map.of());
                var identity=new io.saasforge.expression.model.ExpressionPlanIdentity(io.saasforge.expression.model.ExpressionScopeKey.app(22L),"file-parse-profile","scalar-persist",1L,"literal","inputs/value");
                var plan=support.expressions.compile(definition,Map.of(),identity,io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH);
                var result=support.expressions.evaluate(plan,Map.of());
                var persisted=io.saasforge.common.json.JsonContractSupport.canonicalTree(io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(result));
                var restored=io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult.parse(persisted);
                if(type==io.saasforge.expression.model.ExpectedResultType.NUMBER)assertThat(restored.value()).isInstanceOf(BigDecimal.class);
                else assertThat(restored.value()).isEqualTo("1");
                assertThat(restored.resultDigest()).isEqualTo(result.resultDigest());
            }
        }
    }

}
