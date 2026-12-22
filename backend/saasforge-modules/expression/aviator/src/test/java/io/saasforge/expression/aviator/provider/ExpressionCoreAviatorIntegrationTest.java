package io.saasforge.expression.aviator.provider;

import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.adapter.metrics.NoopExpressionMetrics;
import io.saasforge.expression.application.DefaultExpressionCompiler;
import io.saasforge.expression.application.DefaultExpressionEvaluator;
import io.saasforge.expression.application.ExpressionContextSanitizer;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionCoreAviatorIntegrationTest {
    private final AviatorSafeV1Provider provider = AviatorProviderTestFixtures.provider();
    private final CaffeineExpressionPlanCache cache =
            new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
    private BoundedExpressionExecutor compileExecutor;
    private BoundedExpressionExecutor evaluationExecutor;
    private DefaultExpressionCompiler compiler;
    private DefaultExpressionEvaluator evaluator;

    @BeforeEach
    void setUp() {
        ExpressionEngineRegistry registry = ExpressionEngineRegistry.from(List.of(provider));
        compileExecutor = BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());
        evaluationExecutor = BoundedExpressionExecutor.evaluation(ExpressionExecutionLimits.evaluationDefaults());
        compiler = new DefaultExpressionCompiler(
                registry, cache, compileExecutor, new NoopExpressionMetrics());
        evaluator = new DefaultExpressionEvaluator(
                registry, cache, new ExpressionContextSanitizer(), compileExecutor,
                evaluationExecutor, new NoopExpressionMetrics());
    }

    @AfterEach
    void closeExecutors() {
        compileExecutor.close();
        evaluationExecutor.close();
    }

    @Test
    void canonicalizesEvaluatesAndColdRehydratesThroughTheRealCoreAndProvider() {
        ExpressionCompileRequest request = request(
                "canonical", " input.amount>=10 ",
                schema(field("input.amount", ExpressionValueType.NUMBER, false, true)),
                ExpressionHardLimits.defaults());

        PublishedExpressionPlan plan = compiler.compile(request);

        assertThat(plan.definition().source()).isEqualTo("input.amount >= 10");
        assertThat(evaluator.evaluate(
                plan,
                evaluation(request, Map.of("input", Map.of("amount", 10)))).value())
                .isEqualTo(Boolean.TRUE);

        cache.invalidateIdentity(request.identity());

        assertThat(evaluator.evaluate(
                plan,
                evaluation(request, Map.of("input", Map.of("amount", new BigDecimal("10.0"))))).value())
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void preservesNullEqualityAndInequalityAcrossPublicationAndColdRehydration() {
        ExpressionContextSchema schema = schema(
                field("input.optionalValue", ExpressionValueType.STRING, true, false));
        ExpressionCompileRequest isNull = request(
                "is-null", "input.optionalValue == null", schema, ExpressionHardLimits.defaults());
        ExpressionCompileRequest isNotNull = request(
                "is-not-null", "input.optionalValue != null", schema, ExpressionHardLimits.defaults());
        Map<String, Object> nullInput = new LinkedHashMap<>();
        nullInput.put("optionalValue", null);

        PublishedExpressionPlan nullPlan = compiler.compile(isNull);
        PublishedExpressionPlan notNullPlan = compiler.compile(isNotNull);
        cache.invalidateIdentity(isNull.identity());
        cache.invalidateIdentity(isNotNull.identity());

        assertThat(evaluator.evaluate(
                nullPlan, evaluation(isNull, Map.of("input", nullInput))).value()).isEqualTo(Boolean.TRUE);
        assertThat(evaluator.evaluate(
                notNullPlan,
                evaluation(isNotNull, Map.of("input", Map.of("optionalValue", "present")))).value())
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void rejectsMalformedUtf16AndExecutableNumbersAtThePublicCoreBoundaries() {
        for (char surrogate : new char[]{Character.MIN_HIGH_SURROGATE, Character.MIN_LOW_SURROGATE}) {
            ExpressionCompileRequest malformed = request(
                    "surrogate-" + Integer.toHexString(surrogate),
                    "input.value == '" + surrogate + "'",
                    schema(field("input.value", ExpressionValueType.STRING, false, true)),
                    ExpressionHardLimits.defaults());
            assertThatThrownBy(() -> compiler.compile(malformed))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(throwable -> ((ExpressionException) throwable).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID);
        }

        ExpressionCompileRequest numeric = request(
                "hostile-number", "input.amount >= 10",
                schema(field("input.amount", ExpressionValueType.NUMBER, false, true)),
                ExpressionHardLimits.defaults());
        PublishedExpressionPlan numericPlan = compiler.compile(numeric);
        AtomicBoolean invoked = new AtomicBoolean();

        assertThatThrownBy(() -> evaluator.evaluate(
                numericPlan,
                evaluation(numeric, Map.of("input", Map.of("amount", new HostileNumber(invoked))))))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
        assertThat(invoked).isFalse();
    }

    @Test
    void enforcesCollectionCompatibilityAtCompileAndRuntimeWhileAllowingValidMembership() {
        ExpressionContextSchema numericSchema = schema(
                listField("variables.candidates", ExpressionValueType.NUMBER, false, true),
                field("input.numberCandidate", ExpressionValueType.NUMBER, false, true),
                field("input.stringCandidate", ExpressionValueType.STRING, false, true));
        ExpressionCompileRequest mismatch = request(
                "list-mismatch",
                "include(variables.candidates, input.stringCandidate)",
                numericSchema,
                ExpressionHardLimits.defaults());

        assertThatThrownBy(() -> compiler.compile(mismatch))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);

        ExpressionCompileRequest numeric = request(
                "numeric-membership",
                "include(variables.candidates, input.numberCandidate)",
                numericSchema,
                ExpressionHardLimits.defaults());
        PublishedExpressionPlan numericPlan = compiler.compile(numeric);
        assertThat(evaluator.evaluate(
                numericPlan,
                evaluation(numeric, Map.of(
                        "variables", Map.of("candidates", List.of(1, 2)),
                        "input", Map.of("numberCandidate", 2, "stringCandidate", "2")))).value())
                .isEqualTo(Boolean.TRUE);

        assertThatThrownBy(() -> evaluator.evaluate(
                numericPlan,
                evaluation(numeric, Map.of(
                        "variables", Map.of("candidates", List.of(1, "2")),
                        "input", Map.of("numberCandidate", 1, "stringCandidate", "2")))))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);

        ExpressionContextSchema stringSchema = schema(
                listField("variables.candidates", ExpressionValueType.STRING, false, true),
                field("input.candidate", ExpressionValueType.STRING, false, true));
        ExpressionCompileRequest string = request(
                "string-membership",
                "include(variables.candidates, input.candidate)",
                stringSchema,
                ExpressionHardLimits.defaults());
        PublishedExpressionPlan stringPlan = compiler.compile(string);
        assertThat(evaluator.evaluate(
                stringPlan,
                evaluation(string, Map.of(
                        "variables", Map.of("candidates", List.of("HK", "US")),
                        "input", Map.of("candidate", "HK")))).value())
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void roundTripsAPlanWhoseBudgetsAreLowerThanEveryRuntimeMaximum() {
        ExpressionHardLimits maximum = ExpressionHardLimits.defaults();
        ExpressionHardLimits lower = new ExpressionHardLimits(
                2048, 256, 256, 16, 32768, 8, 128, 4096,
                7, Duration.ofMillis(5), Duration.ofMillis(50), Duration.ofMillis(100));
        ExpressionCompileRequest request = request(
                "lower-budgets", "input.amount >= 10",
                schema(field("input.amount", ExpressionValueType.NUMBER, false, true)), lower);

        PublishedExpressionPlan plan = compiler.compile(request);
        AviatorCompiledExpression warm = (AviatorCompiledExpression) cache.get(
                cacheKey(request, plan)).orElseThrow();
        cache.invalidateIdentity(request.identity());

        assertThat(plan.policySnapshot().hardLimits()).isEqualTo(lower);
        assertThat(lower.aviatorLoopCount()).isLessThan(maximum.aviatorLoopCount());
        assertThat(lower.aviatorTimeout()).isLessThan(maximum.aviatorTimeout());
        assertThat(warm.aviatorLoopCount()).isEqualTo(7);
        assertThat(warm.aviatorTimeoutMillis()).isEqualTo(5L);
        assertThat(evaluator.evaluate(
                plan, evaluation(request, Map.of("input", Map.of("amount", 10)))).value())
                .isEqualTo(Boolean.TRUE);
        AviatorCompiledExpression cold = (AviatorCompiledExpression) cache.get(
                cacheKey(request, plan)).orElseThrow();
        assertThat(cold.aviatorLoopCount()).isEqualTo(7);
        assertThat(cold.aviatorTimeoutMillis()).isEqualTo(5L);
    }

    private static ExpressionCompileRequest request(
            String expressionKey,
            String source,
            ExpressionContextSchema schema,
            ExpressionHardLimits limits) {
        ExpressionPlanIdentity identity = new ExpressionPlanIdentity(
                ExpressionScopeKey.app(11L), "integration", "resource-1", 1L,
                "component-1", expressionKey);
        return new ExpressionCompileRequest(
                identity,
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", source),
                schema,
                new ExpressionPolicy(
                        "AVIATOR_SAFE_V1",
                        ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                        Set.of("input", "workflow", "variables", "evaluation"),
                        Set.of("include", "contains", "exists"),
                        limits),
                ExpectedResultType.BOOLEAN);
    }

    private static ExpressionEvaluationRequest evaluation(
            ExpressionCompileRequest request,
            Map<String, Object> context) {
        return new ExpressionEvaluationRequest(request.identity(), context);
    }

    private static ExpressionContextSchema schema(ExpressionSchemaField... fields) {
        return new ExpressionContextSchema("integration-v1", List.of(fields));
    }

    private static ExpressionSchemaField field(
            String path,
            ExpressionValueType type,
            boolean nullable,
            boolean required) {
        return new ExpressionSchemaField(path, type, null, nullable, required, "PUBLIC");
    }

    private static ExpressionSchemaField listField(
            String path,
            ExpressionValueType elementType,
            boolean nullable,
            boolean required) {
        return new ExpressionSchemaField(
                path, ExpressionValueType.LIST, elementType, nullable, required, "PUBLIC");
    }

    private static ExpressionPlanCacheKey cacheKey(
            ExpressionCompileRequest request,
            PublishedExpressionPlan plan) {
        return new ExpressionPlanCacheKey(
                request.identity(),
                plan.definition().providerCode(),
                plan.definition().providerContractVersion(),
                plan.definition().dialectVersion(),
                plan.securityProfileVersion(),
                plan.engineArtifactVersion(),
                plan.functionRegistryDigest(),
                plan.contextSchemaDigest(),
                plan.policyDigest(),
                plan.normalizedExpressionDigest());
    }

    private static final class HostileNumber extends Number {
        private final AtomicBoolean invoked;

        private HostileNumber(AtomicBoolean invoked) {
            this.invoked = invoked;
        }

        @Override
        public int intValue() {
            return signal();
        }

        @Override
        public long longValue() {
            return signal();
        }

        @Override
        public float floatValue() {
            return signal();
        }

        @Override
        public double doubleValue() {
            return signal();
        }

        @Override
        public String toString() {
            signal();
            return "0";
        }

        private int signal() {
            invoked.set(true);
            throw new AssertionError("Hostile Number method must not be invoked");
        }
    }
}
