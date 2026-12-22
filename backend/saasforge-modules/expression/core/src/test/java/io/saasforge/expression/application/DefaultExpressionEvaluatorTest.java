package io.saasforge.expression.application;

import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import io.saasforge.expression.support.ExpressionTestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.evaluationRequest;
import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.compileRequest;
import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.publishedPlan;
import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.validContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultExpressionEvaluatorTest {
    private final ExpressionEngineProvider provider = mock(ExpressionEngineProvider.class);
    private final ExpressionMetrics metrics = mock(ExpressionMetrics.class);
    private final CaffeineExpressionPlanCache cache =
            new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
    private BoundedExpressionExecutor compileExecutor;
    private BoundedExpressionExecutor evaluationExecutor;
    private DefaultExpressionEvaluator evaluator;
    private PublishedExpressionPlan plan;

    @BeforeEach
    void setUp() {
        plan = publishedPlan();
        ExpressionProviderCoordinates coordinates = new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
        when(provider.descriptor()).thenReturn(
                new ExpressionProviderDescriptor(coordinates, "AVIATOR_SAFE_V1", "5.4.4", java.util.Optional.empty(), testCapabilities()));
        compileExecutor = BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());
        evaluationExecutor = BoundedExpressionExecutor.evaluation(ExpressionExecutionLimits.evaluationDefaults());
        evaluator = new DefaultExpressionEvaluator(
                ExpressionEngineRegistry.from(List.of(provider)), cache, new ExpressionContextSanitizer(),
                compileExecutor, evaluationExecutor, metrics);
    }

    @AfterEach
    void closeExecutors() {
        compileExecutor.close();
        evaluationExecutor.close();
    }

    @Test
    void compilesOnceAndEvaluatorRehydratesExactPublishedPlanAfterCacheMiss() {
        CompiledExpression compiled = ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest());
        when(provider.compile(any())).thenReturn(new ExpressionCompilation(plan, compiled, List.of()));
        when(provider.rehydrate(plan)).thenReturn(compiled);
        when(provider.evaluate(any(), any())).thenReturn(result(Boolean.TRUE));
        DefaultExpressionCompiler compiler = new DefaultExpressionCompiler(
                ExpressionEngineRegistry.from(List.of(provider)), cache, compileExecutor, metrics);

        PublishedExpressionPlan compiledPlan = compiler.compile(compileRequest());
        cache.invalidateIdentity(compileRequest().identity());

        ExpressionEvaluationResult result = evaluator.evaluate(compiledPlan, evaluationRequest());

        assertThat(result.value()).isEqualTo(Boolean.TRUE);
        verify(provider, times(1)).compile(any());
        verify(provider, times(1)).rehydrate(plan);
        verify(provider, times(1)).evaluate(any(CompiledExpression.class), any(ExpressionEvaluationRequest.class));
    }

    @Test
    void refusesOpaquePlanWhoseCoordinatesOrDigestDoNotMatchPublishedPlan() {
        when(provider.rehydrate(plan)).thenReturn(ExpressionTestFixtures.compiled("sha256:other"));

        assertThatThrownBy(() -> evaluator.evaluate(plan, evaluationRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void appliesTheLowerPublishedDeadlineWhileColdRehydrating() {
        PublishedExpressionPlan lowerPlan = planWithDeadlines(
                Duration.ofMillis(10), Duration.ofMillis(100));
        ScheduledExecutorService release = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        when(provider.rehydrate(lowerPlan)).thenAnswer(ignored -> {
            release.schedule(blocker::countDown, 75, TimeUnit.MILLISECONDS);
            blocker.await();
            return ExpressionTestFixtures.compiled(lowerPlan.normalizedExpressionDigest());
        });

        try {
            assertThatThrownBy(() -> evaluator.evaluate(lowerPlan, evaluationRequest()))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(exception -> ((ExpressionException) exception).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
        } finally {
            blocker.countDown();
            release.shutdownNow();
        }
    }

    @Test
    void appliesTheLowerPublishedEvaluationDeadline() {
        PublishedExpressionPlan lowerPlan = planWithDeadlines(
                Duration.ofMillis(200), Duration.ofMillis(10));
        CompiledExpression compiled = ExpressionTestFixtures.compiled(
                lowerPlan.normalizedExpressionDigest());
        cache.put(DefaultExpressionCompiler.key(evaluationRequest().identity(), lowerPlan), compiled);
        ScheduledExecutorService release = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        when(provider.evaluate(compiled, evaluationRequest())).thenAnswer(ignored -> {
            release.schedule(blocker::countDown, 75, TimeUnit.MILLISECONDS);
            blocker.await();
            return result(Boolean.TRUE);
        });

        try {
            assertThatThrownBy(() -> evaluator.evaluate(lowerPlan, evaluationRequest()))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(exception -> ((ExpressionException) exception).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT);
        } finally {
            blocker.countDown();
            release.shutdownNow();
        }
    }

    @Test
    void sanitizesAndNormalizesContextBeforeProviderEvaluation() {
        CompiledExpression compiled = ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest());
        when(provider.rehydrate(plan)).thenReturn(compiled);
        when(provider.evaluate(any(), any())).thenReturn(result(Boolean.TRUE));
        ExpressionEvaluationRequest request = new ExpressionEvaluationRequest(
                evaluationRequest().identity(), Map.of("input", Map.of("amount", 10.0D)));

        evaluator.evaluate(plan, request);

        ArgumentCaptor<ExpressionEvaluationRequest> captor =
                ArgumentCaptor.forClass(ExpressionEvaluationRequest.class);
        verify(provider).evaluate(any(), captor.capture());
        assertThat((BigDecimal) ((Map<?, ?>) captor.getValue().context().get("input")).get("amount"))
                .isEqualByComparingTo(new BigDecimal("10"));
        assertThat(captor.getValue().context()).isNotSameAs(request.context());
    }

    @Test
    void rejectsNonBooleanResultWhenPublishedTypeIsBoolean() {
        when(provider.rehydrate(plan))
                .thenReturn(ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest()));
        when(provider.evaluate(any(), any())).thenReturn(result("true"));

        assertThatThrownBy(() -> evaluator.evaluate(plan, evaluationRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_RESULT_INVALID);
    }

    @Test
    void rejectsANullProviderResultWithTheStableResultCode() {
        when(provider.rehydrate(plan))
                .thenReturn(ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest()));
        when(provider.evaluate(any(), any())).thenReturn(null);

        assertThatThrownBy(() -> evaluator.evaluate(plan, evaluationRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_RESULT_INVALID);
    }

    @Test
    void doesNotCacheRehydrationFailuresAndSwallowsMetricsFailures() {
        CompiledExpression compiled = ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest());
        when(provider.rehydrate(plan))
                .thenThrow(new IllegalStateException("temporary"))
                .thenReturn(compiled);
        when(provider.evaluate(any(), any())).thenReturn(result(Boolean.TRUE));

        assertThatThrownBy(() -> evaluator.evaluate(plan, evaluationRequest()))
                .isInstanceOf(IllegalStateException.class);
        doThrow(new IllegalStateException("metrics unavailable"))
                .when(metrics).evaluate(any(), any(), any(), any(), any(), any());

        assertThat(evaluator.evaluate(plan, new ExpressionEvaluationRequest(
                evaluationRequest().identity(), validContext())).value()).isEqualTo(Boolean.TRUE);
        verify(provider, times(2)).rehydrate(plan);
    }

    private static ExpressionEvaluationResult result(Object value) {
        return new ExpressionEvaluationResult(value, new ExpressionEvaluationReceipt(
                "AVIATOR", "SAFE_V1", "AVIATOR_SAFE_V1",
                "sha256:source", "sha256:policy", 1L, "SUCCESS"));
    }

    private static PublishedExpressionPlan planWithDeadlines(
            Duration compileDeadline,
            Duration evaluationDeadline) {
        PublishedExpressionPlan base = publishedPlan();
        ExpressionHardLimits maximum = base.policySnapshot().hardLimits();
        ExpressionHardLimits limits = new ExpressionHardLimits(
                maximum.sourceBytes(), maximum.tokenCount(), maximum.astNodes(), maximum.astDepth(),
                maximum.contextBytes(), maximum.contextDepth(), maximum.collectionEntries(),
                maximum.stringBytes(), maximum.aviatorLoopCount(), maximum.aviatorTimeout(),
                evaluationDeadline, compileDeadline);
        ExpressionPolicy policy = new ExpressionPolicy(
                base.policySnapshot().securityProfileVersion(),
                base.policySnapshot().trustLevel(),
                base.policySnapshot().allowedVariableRoots(),
                base.policySnapshot().allowedFunctions(),
                limits);
        ExpressionDigestService digests = new ExpressionDigestService();
        return new PublishedExpressionPlan(
                base.definition(), base.contextSchemaSnapshot(), policy,
                base.engineArtifactVersion(), base.securityProfileVersion(),
                base.normalizedExpressionDigest(), base.functionRegistryDigest(),
                base.contextSchemaDigest(), digests.policyDigest(policy), base.resultType());
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
