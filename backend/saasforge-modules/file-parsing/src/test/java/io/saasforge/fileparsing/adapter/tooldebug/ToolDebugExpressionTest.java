package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.application.DefaultExpressionCompiler;
import io.saasforge.expression.application.DefaultExpressionEvaluator;
import io.saasforge.expression.application.ExpressionContextSanitizer;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.aviator.provider.AviatorSafeV1EvaluatorFactory;
import io.saasforge.expression.aviator.provider.AviatorSafeV1FunctionRegistry;
import io.saasforge.expression.aviator.provider.AviatorSafeV1Provider;
import io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter;
import io.saasforge.expression.aviator.safev1.SafeV1Parser;
import io.saasforge.expression.aviator.safev1.SafeV1TypeChecker;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolDebugExpressionTest {
    @Test void invalidAuthoredExpressionsAreSafeClientErrorsWhileRuntimeFailuresRemainDistinct() {
        var json=JsonContractSupport.strictMapper();
        try(var compile=BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());var evaluate=BoundedExpressionExecutor.evaluation(ExpressionExecutionLimits.evaluationDefaults())) {
            var provider=new AviatorSafeV1Provider(new AviatorSafeV1EvaluatorFactory(),new SafeV1Parser(),new SafeV1TypeChecker(),new SafeV1CanonicalEmitter(),new AviatorSafeV1FunctionRegistry(),new ExpressionDigestService());
            var providers=ExpressionEngineRegistry.from(List.of(provider));var cache=new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);var metrics=mock(ExpressionMetrics.class);
            var compiler=new DefaultExpressionCompiler(providers,cache,compile,metrics);var evaluator=new DefaultExpressionEvaluator(providers,cache,new ExpressionContextSanitizer(),compile,evaluate,metrics);
            var ports=new BuiltinToolDebugOperations.Dependencies(null,FileParseProjectionTransformRegistry.builtins(json),null,null,ToolDebugAlgorithmsTest.synchronousCalls(),null,null,null,null,null,null,null,null,null,compiler,evaluator,providers,null,null,json);
            var scope=new ToolDebugLocalOperations.SecurityContextHolder(10L,7L,"test");
            var definition=json.readTree("{\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"input.amount > 3\"},\"resultType\":\"BOOLEAN\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"amount\":{\"type\":\"number\"}},\"required\":[\"amount\"],\"additionalProperties\":false}}");
            var inputs=List.of("amount > 10", "input.amount", "input.missing > 3", "forbidden(input.amount)");
            org.junit.jupiter.api.Assertions.assertAll(inputs.stream().<org.junit.jupiter.api.function.Executable>map(source -> () -> {
                var invalid=(tools.jackson.databind.node.ObjectNode)definition.deepCopy();((tools.jackson.databind.node.ObjectNode)invalid.path("definition")).put("source",source);
                assertThatThrownBy(()->ToolDebugLocalOperations.compileExpression(ports,scope,invalid,true))
                        .isInstanceOf(IllegalArgumentException.class).hasMessage("TOOL_DEBUG_EXPRESSION_DEFINITION_INVALID");
            }));
            var executionSyntax=(tools.jackson.databind.node.ObjectNode)definition.deepCopy();
            ((tools.jackson.databind.node.ObjectNode)executionSyntax.path("definition")).put("source","amount > 10");
            assertThatThrownBy(()->ToolDebugLocalOperations.compileExpression(ports,scope,executionSyntax,false))
                    .isInstanceOf(io.saasforge.expression.error.ExpressionException.class);
            for(var code:List.of(io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                    io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT,
                    io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED,
                    io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_EVALUATION_LIMIT_EXCEEDED,
                    io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_POLICY_REJECTED)) {
                var failure=new io.saasforge.expression.error.ExpressionException(code,"controlled runtime failure");
                var broken=mock(io.saasforge.expression.port.ExpressionCompiler.class);
                when(broken.compileForValidation(org.mockito.ArgumentMatchers.any())).thenThrow(failure);
                var unavailable=new BuiltinToolDebugOperations.Dependencies(null,FileParseProjectionTransformRegistry.builtins(json),null,null,ToolDebugAlgorithmsTest.synchronousCalls(),null,null,null,null,null,null,null,null,null,broken,evaluator,providers,null,null,json);
                assertThatThrownBy(()->ToolDebugLocalOperations.compileExpression(unavailable,scope,definition,true)).isSameAs(failure);
            }
        }
    }

    @Test void evaluatesTheActualSharedSafeProviderAndKeepsItsReceiptInsteadOfTrustingClientBoolean() {
        var json=JsonContractSupport.strictMapper();
        try(var compile=BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());var evaluate=BoundedExpressionExecutor.evaluation(ExpressionExecutionLimits.evaluationDefaults())) {
            var provider=new AviatorSafeV1Provider(new AviatorSafeV1EvaluatorFactory(),new SafeV1Parser(),new SafeV1TypeChecker(),new SafeV1CanonicalEmitter(),new AviatorSafeV1FunctionRegistry(),new ExpressionDigestService());
            var providers=ExpressionEngineRegistry.from(List.of(provider));var cache=new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);var metrics=mock(ExpressionMetrics.class);
            var compiler=new DefaultExpressionCompiler(providers,cache,compile,metrics);var evaluator=new DefaultExpressionEvaluator(providers,cache,new ExpressionContextSanitizer(),compile,evaluate,metrics);
            var ports=new BuiltinToolDebugOperations.Dependencies(null,FileParseProjectionTransformRegistry.builtins(json),null,null,ToolDebugAlgorithmsTest.synchronousCalls(),null,null,null,null,null,null,null,null,null,compiler,evaluator,providers,null,null,json);
            var input=json.readTree("{\"amount\":900719925474099312345}");
            var definition=json.readTree("{\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"input.amount > 3\"},\"resultType\":\"BOOLEAN\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"amount\":{\"type\":\"number\"}},\"required\":[\"amount\"],\"additionalProperties\":false}}");
            var oversized=(tools.jackson.databind.node.ObjectNode)definition.deepCopy();var fields=(tools.jackson.databind.node.ObjectNode)oversized.at("/inputSchema/properties");
            for(int n=0;n<513;n++)fields.putObject("field"+n).put("type","string");
            assertThatThrownBy(()->ToolDebugLocalOperations.compileExpression(ports,new ToolDebugLocalOperations.SecurityContextHolder(10L,7L,"test"),oversized,true)).hasMessage("TOOL_DEBUG_EXPRESSION_SCHEMA_LIMIT");
            var tooLong=(tools.jackson.databind.node.ObjectNode)definition.deepCopy();((tools.jackson.databind.node.ObjectNode)tooLong.path("definition")).put("source","a".repeat(4097));
            assertThatThrownBy(()->ToolDebugLocalOperations.compileExpression(ports,new ToolDebugLocalOperations.SecurityContextHolder(10L,7L,"test"),tooLong,true)).hasMessage("TOOL_DEBUG_EXPRESSION_SOURCE_INVALID");
            var frozen=ToolDebugNativeOperations.freeze(ports,"expression.eval",ToolDebugNativeOperationsTest.user(),input,json.createObjectNode(),definition);
            var context=mock(ToolDebugContext.class);var now=Instant.parse("2026-11-06T00:00:00Z");
            when(context.run()).thenReturn(new ToolDebugRecords.Run(101L,new ToolDebugScope(7L,10L,88L),201L,"expression.eval","2","a".repeat(64),"key",json.createObjectNode(),"b".repeat(64),501L,ToolDebugRecords.State.RUNNING,now,now.plusSeconds(300),now,null,null,null,1,0,null,null,null));
            var tool=org.mockito.Mockito.spy(new ExpressionEvalTool());
            var result=ToolDebugLocalOperations.execute(ports,tool,context,input,json.createObjectNode(),json.readTree(frozen.toString()));
            org.mockito.Mockito.verify(tool).execute(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            assertThat(result.path("value").booleanValue()).isTrue();
            var evidence=org.mockito.ArgumentCaptor.forClass(byte[].class);org.mockito.Mockito.verify(context).store(org.mockito.ArgumentMatchers.eq("EVIDENCE"),org.mockito.ArgumentMatchers.eq("application/json"),evidence.capture());
            assertThat(json.readTree(evidence.getValue()).path("outcome").asString()).isEqualTo("SUCCESS");
            var catalog=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
            var operation=BuiltinToolDebugOperations.create(catalog,ports).getFirst();
            var numeric=(tools.jackson.databind.node.ObjectNode)definition.deepCopy();numeric.put("resultType","NUMBER");
            assertThatThrownBy(()->operation.freeze(ToolDebugNativeOperationsTest.user(),input,json.createObjectNode(),numeric)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(()->ToolDebugLocalOperations.execute(ports,new ExpressionEvalTool(),context,json.readTree("{\"value\":true}"),json.createObjectNode(),frozen)).hasMessage("TOOL_DEBUG_EXPRESSION_INPUT_INVALID");
        }
    }
}
