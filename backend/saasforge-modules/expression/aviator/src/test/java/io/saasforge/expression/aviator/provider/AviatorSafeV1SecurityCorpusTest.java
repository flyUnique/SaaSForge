package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.EvalMode;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.Feature;
import com.googlecode.aviator.Options;
import com.googlecode.aviator.exception.TimeoutException;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.MathContext;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.provider;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.request;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.requestIdentity;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.validContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AviatorSafeV1SecurityCorpusTest {
    private final AviatorSafeV1Provider provider = provider();

    @ParameterizedTest(name = "rejects {0}")
    @MethodSource("forbiddenSources")
    void rejectsUnsafeSourceBeforeExecution(String label, String source) {
        assertThatThrownBy(() -> provider.compile(request(source)))
                .isInstanceOf(ExpressionException.class)
                .satisfies(exception -> assertThat(((ExpressionException) exception).code())
                        .isIn(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID,
                                ExpressionErrorCode.EXPRESSION_FUNCTION_FORBIDDEN,
                                ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID,
                                ExpressionErrorCode.EXPRESSION_POLICY_REJECTED,
                                ExpressionErrorCode.EXPRESSION_COMPLEXITY_EXCEEDED));
    }

    static Stream<Arguments> forbiddenSources() {
        return Stream.of(
                arguments("getClass", "input.getClass() != null"),
                arguments("reflection", "Class.forName('java.lang.Runtime') != nil"),
                arguments("runtime", "Runtime.getRuntime() != nil"),
                arguments("process", "new ProcessBuilder('id') != nil"),
                arguments("file", "new File('/etc/passwd') != nil"),
                arguments("url", "new URL('https://example.com') != nil"),
                arguments("socket", "new Socket('localhost', 80) != nil"),
                arguments("static", "Math.abs(-1) == 1"),
                arguments("use", "use java.lang.System; true"),
                arguments("load", "load('x.av') != nil"),
                arguments("require", "require('io') != nil"),
                arguments("io", "io.slurp('/etc/passwd') != nil"),
                arguments("eval", "eval('true')"),
                arguments("assignment", "x = 1; x == 1"),
                arguments("lambda", "lambda(x) -> x end"),
                arguments("function", "fn f(x) { x }; f(1) == 1"),
                arguments("for", "for x in input.items { x } end"),
                arguments("while", "while true { } end"),
                arguments("print", "println(input.secret) == nil"),
                arguments("time", "now() > 0"),
                arguments("random", "rand() > 0"),
                arguments("regex", "input.value =~ /^(a+)+$/"),
                arguments("negated field", "-input.amount == 1"),
                arguments("negated parentheses", "-(input.amount) == 1"),
                arguments("spaced negative", "input.amount == - 1"),
                arguments("double negative", "input.amount == --1"),
                arguments("positive sign", "input.amount == +1"),
                arguments("subtraction", "input.amount == 1-2"),
                arguments("addition with negative", "input.amount == 1+-2"),
                arguments("exponent", "input.amount == 1e2"),
                arguments("negative exponent", "input.amount == 1e-2"),
                arguments("hexadecimal", "input.amount == 0x10"),
                arguments("unicode digit", "input.amount == \u0661"));
    }

    @Test
    void evaluatorRemainsPrivateInterpreterAndFrozenAfterCompileAndEvaluate() throws Exception {
        int globalFunctionCount = AviatorEvaluator.getInstance().getFuncMap().size();
        AviatorSafeV1Provider isolatedProvider = provider();
        ExpressionCompilation compilation = isolatedProvider.compile(request("input.amount >= 10"));
        isolatedProvider.evaluate(compilation.compiledExpression(),
                new ExpressionEvaluationRequest(requestIdentity(), validContext()));
        AviatorEvaluatorInstance evaluator =
                compiledEvaluator((AviatorCompiledExpression) compilation.compiledExpression());

        assertThat(evaluator).isNotSameAs(AviatorEvaluator.getInstance());
        Object evalMode = option(evaluator, Options.EVAL_MODE);
        Object timeoutMs = option(evaluator, Options.EVAL_TIMEOUT_MS);
        Object maxLoopCount = option(evaluator, Options.MAX_LOOP_COUNT);
        Object serializable = option(evaluator, Options.SERIALIZABLE);
        Object traceEval = option(evaluator, Options.TRACE_EVAL);
        Object floatingPointDecimal = option(
                evaluator, Options.ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL);
        Object integralDecimal = option(
                evaluator, Options.ALWAYS_PARSE_INTEGRAL_NUMBER_INTO_DECIMAL);
        Object userEnvironmentAsTop = option(evaluator, Options.USE_USER_ENV_AS_TOP_ENV_DIRECTLY);
        Object capturingGroups = option(evaluator, Options.PUT_CAPTURING_GROUPS_INTO_ENV);
        Object captureFunctionArguments = option(evaluator, Options.CAPTURE_FUNCTION_ARGS);
        Object mathContext = option(evaluator, Options.MATH_CONTEXT);
        assertThat(evalMode).isEqualTo(EvalMode.INTERPRETER);
        assertThat(Arrays.stream(Feature.values()).filter(evaluator::isFeatureEnabled)).isEmpty();
        assertThat((Set<?>) option(evaluator, Options.ALLOWED_CLASS_SET)).isEmpty();
        assertThat((Set<?>) option(evaluator, Options.ASSIGNABLE_ALLOWED_CLASS_SET)).isEmpty();
        assertThat(evaluator.getFunctionMissing()).isNull();
        assertThat(evaluator.getModuleCache()).doesNotContainKey("io");
        assertThat(evaluator.getFuncMap().keySet()).containsExactlyInAnyOrder("include", "contains", "exists");
        assertThat(((Number) timeoutMs).longValue()).isEqualTo(50L);
        assertThat(maxLoopCount).isEqualTo(1000);
        assertThat(serializable).isEqualTo(Boolean.FALSE);
        assertThat(traceEval).isEqualTo(Boolean.FALSE);
        assertThat(floatingPointDecimal).isEqualTo(Boolean.TRUE);
        assertThat(integralDecimal).isEqualTo(Boolean.TRUE);
        assertThat(userEnvironmentAsTop).isEqualTo(Boolean.FALSE);
        assertThat(capturingGroups).isEqualTo(Boolean.FALSE);
        assertThat(captureFunctionArguments).isEqualTo(Boolean.FALSE);
        assertThat(mathContext).isEqualTo(MathContext.UNLIMITED);
        assertThat(evaluator.isCachedExpressionByDefault()).isFalse();
        assertThat(AviatorEvaluator.getInstance().getFuncMap()).hasSize(globalFunctionCount);
        assertThat(AviatorSafeV1Provider.class.getDeclaredField("baselineEvaluator").getModifiers())
                .matches(modifiers -> java.lang.reflect.Modifier.isPrivate(modifiers)
                        && java.lang.reflect.Modifier.isFinal(modifiers));
        assertThat(Arrays.stream(AviatorSafeV1Provider.class.getMethods())
                .filter(method -> method.getReturnType() == AviatorEvaluatorInstance.class))
                .isEmpty();
    }

    @Test
    void selfCheckFailsSourceFreeWhenConfiguredSecurityOptionDrifts() throws Exception {
        AviatorSafeV1Provider driftedProvider = provider();
        privateEvaluator(driftedProvider).setOption(Options.TRACE_EVAL, true);

        assertThatThrownBy(driftedProvider::selfCheck)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("AVIATOR_SAFE_V1 self-check failed")
                .hasNoCause();
    }

    @Test
    void selfCheckFailsWhenMathContextDriftsFromExactDecimalParsing() throws Exception {
        AviatorSafeV1Provider driftedProvider = provider();
        privateEvaluator(driftedProvider).setOption(Options.MATH_CONTEXT, MathContext.DECIMAL128);

        assertThatThrownBy(driftedProvider::selfCheck)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("AVIATOR_SAFE_V1 self-check failed")
                .hasNoCause();
    }

    @Test
    void rejectsUnknownVariableAndFunction() {
        assertThatThrownBy(() -> provider.compile(request("input.unknown == 1")))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID);
        assertThatThrownBy(() -> provider.compile(request("mystery(input.amount)")))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_FUNCTION_FORBIDDEN);
    }

    @Test
    void mapsEngineTimeoutToStableSafeError() throws Exception {
        AviatorCompiledExpression original = (AviatorCompiledExpression) provider
                .compile(request("input.amount >= 10")).compiledExpression();
        Expression timedOut = mock(Expression.class);
        when(timedOut.execute(anyMap())).thenThrow(new TimeoutException("secret source and context"));
        AviatorCompiledExpression compiled = new AviatorCompiledExpression(
                original.coordinates(), original.normalizedExpressionDigest(),
                original.securityProfileVersion(), original.engineArtifactVersion(),
                original.policyDigest(), original.resultType(), compiledEvaluator(original), timedOut,
                original.estimatedWeightBytes());

        assertThatThrownBy(() -> provider.evaluate(
                compiled, new ExpressionEvaluationRequest(requestIdentity(), validContext())))
                .isInstanceOf(ExpressionException.class)
                .satisfies(exception -> {
                    ExpressionException safe = (ExpressionException) exception;
                    assertThat(safe.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT);
                    assertThat(safe.getMessage()).doesNotContain("secret", "source", "context");
                });
    }

    @Test
    void mapsDeterministicRuntimeTypeFailureToStableContextError() {
        ExpressionCompilation compilation = provider.compile(request(
                "include(variables.highRiskRegions, input.applicantRegion)"));
        Map<String, Object> invalidContext = Map.of(
                "input", Map.of("applicantRegion", "HK"),
                "variables", Map.of("highRiskRegions", "HK"));

        assertThatThrownBy(() -> provider.evaluate(
                compilation.compiledExpression(),
                new ExpressionEvaluationRequest(requestIdentity(), invalidContext)))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
    }

    @Test
    void mapsUnexpectedEngineFailureWithoutLeakingEngineDetails() throws Exception {
        AviatorCompiledExpression original = (AviatorCompiledExpression) provider
                .compile(request("input.amount >= 10")).compiledExpression();
        Expression failed = mock(Expression.class);
        when(failed.execute(anyMap())).thenThrow(new IllegalStateException("secret engine detail"));
        AviatorCompiledExpression compiled = new AviatorCompiledExpression(
                original.coordinates(), original.normalizedExpressionDigest(),
                original.securityProfileVersion(), original.engineArtifactVersion(),
                original.policyDigest(), original.resultType(), compiledEvaluator(original), failed,
                original.estimatedWeightBytes());

        assertThatThrownBy(() -> provider.evaluate(
                compiled, new ExpressionEvaluationRequest(requestIdentity(), validContext())))
                .isInstanceOf(ExpressionException.class)
                .satisfies(exception -> {
                    ExpressionException safe = (ExpressionException) exception;
                    assertThat(safe.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR);
                    assertThat(safe.getMessage()).doesNotContain("secret", "engine", "detail");
                });
    }

    private static AviatorEvaluatorInstance privateEvaluator(AviatorSafeV1Provider provider) throws Exception {
        Field field = AviatorSafeV1Provider.class.getDeclaredField("baselineEvaluator");
        field.setAccessible(true);
        return (AviatorEvaluatorInstance) field.get(provider);
    }

    private static AviatorEvaluatorInstance compiledEvaluator(
            AviatorCompiledExpression compiled) throws Exception {
        Field field = AviatorCompiledExpression.class.getDeclaredField("evaluator");
        field.setAccessible(true);
        return (AviatorEvaluatorInstance) field.get(compiled);
    }

    private static Object option(AviatorEvaluatorInstance evaluator, Options option) {
        return option.intoObject(evaluator.getOptionValue(option));
    }
}
