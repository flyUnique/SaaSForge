package io.saasforge.expression.application;

import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.port.ExpressionPlanCache;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import io.saasforge.expression.support.ExpressionTestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.compileRequest;
import static io.saasforge.expression.support.ExpressionRuntimeTestFixtures.publishedPlan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultExpressionCompilerTest {
    private final ExpressionEngineProvider provider = mock(ExpressionEngineProvider.class);
    private final ExpressionMetrics metrics = mock(ExpressionMetrics.class);
    private final CaffeineExpressionPlanCache cache =
            new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
    private BoundedExpressionExecutor compileExecutor;
    private DefaultExpressionCompiler compiler;

    @BeforeEach
    void setUp() {
        ExpressionProviderCoordinates coordinates = new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
        when(provider.descriptor()).thenReturn(
                new ExpressionProviderDescriptor(coordinates, "AVIATOR_SAFE_V1", "5.4.4", java.util.Optional.empty(), testCapabilities()));
        compileExecutor = BoundedExpressionExecutor.compile(ExpressionExecutionLimits.compileDefaults());
        compiler = new DefaultExpressionCompiler(
                ExpressionEngineRegistry.from(List.of(provider)), cache, compileExecutor, metrics);
    }

    @AfterEach
    void closeExecutor() {
        compileExecutor.close();
    }

    @Test
    void validatesEachAuthorRequestBeforeUsingTheCanonicalCompiledObjectCache() {
        PublishedExpressionPlan plan = publishedPlan();
        CompiledExpression compiled = ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest());
        when(provider.compile(any())).thenReturn(new ExpressionCompilation(plan, compiled, List.of()));

        assertThat(compiler.compile(compileRequest())).isEqualTo(plan);
        assertThat(compiler.compile(compileRequest())).isEqualTo(plan);

        verify(provider, times(2)).compile(compileRequest());
    }

    @Test
    void validatesAPlanWithoutReadingWritingOrMeasuringTheExecutableCache() {
        ExpressionPlanCache validationCache = mock(ExpressionPlanCache.class);
        DefaultExpressionCompiler validationCompiler = new DefaultExpressionCompiler(
                ExpressionEngineRegistry.from(List.of(provider)),
                validationCache,
                compileExecutor,
                metrics);
        PublishedExpressionPlan plan = publishedPlan();
        CompiledExpression compiled = ExpressionTestFixtures.compiled(
                plan.normalizedExpressionDigest());
        when(provider.compile(compileRequest())).thenReturn(
                new ExpressionCompilation(plan, compiled, List.of()));

        assertThat(validationCompiler.compileForValidation(compileRequest())).isEqualTo(plan);

        verify(provider).compile(compileRequest());
        verifyNoInteractions(validationCache);
        verify(metrics, never()).cacheRequest(any(), any(), any(), any());
        verify(metrics).compile(
                eq("AVIATOR"), eq("SAFE_V1"), eq("AVIATOR_SAFE_V1"),
                eq(ExpressionMetrics.Outcome.SUCCESS),
                eq(ExpressionMetrics.Error.NONE),
                org.mockito.ArgumentMatchers.any(Duration.class));
    }

    @Test
    void validationCompilationRejectsProviderAndDigestFailuresWithoutCacheAccess() {
        ExpressionPlanCache validationCache = mock(ExpressionPlanCache.class);
        DefaultExpressionCompiler validationCompiler = new DefaultExpressionCompiler(
                ExpressionEngineRegistry.from(List.of(provider)),
                validationCache,
                compileExecutor,
                metrics);
        ExpressionException syntax = new ExpressionException(
                ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID,
                "SAFE_V1 syntax is invalid");
        when(provider.compile(compileRequest())).thenThrow(syntax);

        assertThatThrownBy(() -> validationCompiler.compileForValidation(compileRequest()))
                .isSameAs(syntax);
        verifyNoInteractions(validationCache);
        verify(metrics).compile(
                eq("AVIATOR"), eq("SAFE_V1"), eq("AVIATOR_SAFE_V1"),
                eq(ExpressionMetrics.Outcome.FAILURE),
                eq(ExpressionMetrics.Error.EXPRESSION_SYNTAX_INVALID),
                org.mockito.ArgumentMatchers.any(Duration.class));
        verify(metrics).rejected(
                "AVIATOR", "SAFE_V1", "AVIATOR_SAFE_V1",
                ExpressionMetrics.Phase.COMPILE,
                ExpressionMetrics.Error.EXPRESSION_SYNTAX_INVALID);

        org.mockito.Mockito.reset(provider, metrics);
        ExpressionProviderCoordinates coordinates = new ExpressionProviderCoordinates(
                "AVIATOR", "1", "SAFE_V1");
        when(provider.descriptor()).thenReturn(
                new ExpressionProviderDescriptor(coordinates, "AVIATOR_SAFE_V1", "5.4.4", java.util.Optional.empty(), testCapabilities()));
        PublishedExpressionPlan plan = publishedPlan();
        when(provider.compile(compileRequest())).thenReturn(new ExpressionCompilation(
                plan, ExpressionTestFixtures.compiled("sha256:other"), List.of()));

        assertThatThrownBy(() -> validationCompiler.compileForValidation(compileRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
        verifyNoInteractions(validationCache);
        verify(metrics, never()).cacheRequest(any(), any(), any(), any());
    }

    @Test
    void validationCompilationUsesThePublishedCompileDeadlineWithoutCacheAccess() {
        ExpressionPlanCache validationCache = mock(ExpressionPlanCache.class);
        DefaultExpressionCompiler validationCompiler = new DefaultExpressionCompiler(
                ExpressionEngineRegistry.from(List.of(provider)),
                validationCache,
                compileExecutor,
                metrics);
        ExpressionHardLimits lowerLimits = limits(
                Duration.ofMillis(10), Duration.ofMillis(100));
        ExpressionCompileRequest request = requestWithSource(
                compileRequest().definition().source(), lowerLimits);
        ScheduledExecutorService release = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        release.schedule(blocker::countDown, 75, TimeUnit.MILLISECONDS);
        when(provider.compile(request)).thenAnswer(ignored -> {
            blocker.await();
            throw new AssertionError("unreachable");
        });

        try {
            assertThatThrownBy(() -> validationCompiler.compileForValidation(request))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(throwable -> ((ExpressionException) throwable).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
            verifyNoInteractions(validationCache);
            verify(metrics, never()).cacheRequest(any(), any(), any(), any());
        } finally {
            blocker.countDown();
            release.shutdownNow();
        }
    }

    @Test
    void acceptsProviderCanonicalSourceAndCachesOnlyTheReturnedPlanIdentity() {
        ExpressionCompileRequest request = requestWithSource(" input.amount>=10 ",
                ExpressionHardLimits.defaults());
        PublishedExpressionPlan canonicalPlan = planFor(request, "input.amount >= 10");
        CompiledExpression compiled = ExpressionTestFixtures.compiled(
                canonicalPlan.normalizedExpressionDigest());
        when(provider.compile(request)).thenReturn(
                new ExpressionCompilation(canonicalPlan, compiled, List.of()));

        PublishedExpressionPlan result = compiler.compile(request);

        assertThat(result).isEqualTo(canonicalPlan);
        assertThat(result.definition().source()).isEqualTo("input.amount >= 10");
        assertThat(cache.get(new ExpressionPlanCacheKey(
                request.identity(),
                canonicalPlan.definition().providerCode(),
                canonicalPlan.definition().providerContractVersion(),
                canonicalPlan.definition().dialectVersion(),
                canonicalPlan.securityProfileVersion(),
                canonicalPlan.engineArtifactVersion(),
                canonicalPlan.functionRegistryDigest(),
                canonicalPlan.contextSchemaDigest(),
                canonicalPlan.policyDigest(),
                canonicalPlan.normalizedExpressionDigest()))).containsSame(compiled);
    }

    @Test
    void appliesTheLowerPublishedCompileDeadline() {
        ExpressionHardLimits lowerLimits = limits(
                Duration.ofMillis(10), Duration.ofMillis(100));
        ExpressionCompileRequest request = requestWithSource(
                compileRequest().definition().source(), lowerLimits);
        PublishedExpressionPlan plan = planFor(request, request.definition().source());
        ScheduledExecutorService release = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        release.schedule(blocker::countDown, 75, TimeUnit.MILLISECONDS);
        when(provider.compile(request)).thenAnswer(ignored -> {
            blocker.await();
            return new ExpressionCompilation(
                    plan,
                    ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest()),
                    List.of());
        });

        try {
            assertThatThrownBy(() -> compiler.compile(request))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(throwable -> ((ExpressionException) throwable).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
        } finally {
            blocker.countDown();
            release.shutdownNow();
        }
    }

    @Test
    void wrapsUnexpectedProviderFailuresAtThePublicCompilerBoundary() {
        when(provider.compile(any())).thenThrow(
                new IllegalStateException("engine-detail customer-secret"));

        assertThatThrownBy(() -> compiler.compile(compileRequest()))
                .isInstanceOf(ExpressionException.class)
                .satisfies(throwable -> {
                    ExpressionException exception = (ExpressionException) throwable;
                    assertThat(exception.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR);
                    assertThat(exception.getMessage())
                            .isEqualTo("Expression compilation failed")
                            .doesNotContain("engine-detail", "customer-secret");
                });
    }

    @Test
    void delegatesMalformedAuthorSourceToProviderValidationBeforeAnyCoreDigest() {
        ExpressionCompileRequest malformed = requestWithSource(
                "input.amount == '\uD800'", ExpressionHardLimits.defaults());
        ExpressionException syntax = new ExpressionException(
                ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID,
                "SAFE_V1 syntax is invalid");
        when(provider.compile(malformed)).thenThrow(syntax);

        assertThatThrownBy(() -> compiler.compile(malformed)).isSameAs(syntax);
        verify(provider).compile(malformed);
    }

    @Test
    void rejectsProviderCompilationWhoseOpaqueCoordinatesOrPublishedDigestsDiffer() {
        PublishedExpressionPlan plan = publishedPlan();
        when(provider.compile(any())).thenReturn(new ExpressionCompilation(
                plan, ExpressionTestFixtures.compiled("sha256:other"), List.of()));

        assertThatThrownBy(() -> compiler.compile(compileRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void rejectsACompiledCacheEntryThatDoesNotMatchThePublishedPlan() {
        PublishedExpressionPlan plan = publishedPlan();
        when(provider.compile(any())).thenReturn(new ExpressionCompilation(
                plan, ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest()), List.of()));
        cache.put(new ExpressionPlanCacheKey(
                        compileRequest().identity(),
                        plan.definition().providerCode(), plan.definition().providerContractVersion(),
                        plan.definition().dialectVersion(), plan.securityProfileVersion(),
                        plan.engineArtifactVersion(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.normalizedExpressionDigest()),
                ExpressionTestFixtures.compiled("sha256:other"));

        assertThatThrownBy(() -> compiler.compile(compileRequest()))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void usesTheBoundedTwoHundredMillisecondCompileExecutor() {
        when(provider.compile(any())).thenAnswer(ignored -> {
            new CountDownLatch(1).await();
            throw new AssertionError("unreachable");
        });

        assertThatThrownBy(() -> compiler.compile(compileRequest()))
                .isInstanceOf(ExpressionException.class)
                .satisfies(throwable -> {
                    ExpressionException exception = (ExpressionException) throwable;
                    assertThat(exception.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
                    assertThat(exception.retryable()).isTrue();
                });
    }

    @Test
    void swallowsMetricsFailuresWithoutChangingCompilationResult() {
        PublishedExpressionPlan plan = publishedPlan();
        when(provider.compile(any())).thenReturn(new ExpressionCompilation(
                plan, ExpressionTestFixtures.compiled(plan.normalizedExpressionDigest()), List.of()));
        org.mockito.Mockito.doThrow(new IllegalStateException("metrics unavailable"))
                .when(metrics).compile(any(), any(), any(), any(), any(), any());

        assertThat(compiler.compile(compileRequest())).isEqualTo(plan);
    }

    private static ExpressionCompileRequest requestWithSource(
            String source,
            ExpressionHardLimits limits) {
        ExpressionCompileRequest base = compileRequest();
        ExpressionPolicy policy = new ExpressionPolicy(
                base.policy().securityProfileVersion(),
                base.policy().trustLevel(),
                base.policy().allowedVariableRoots(),
                base.policy().allowedFunctions(),
                limits);
        return new ExpressionCompileRequest(
                base.identity(),
                new ExpressionDefinition(
                        base.definition().providerCode(),
                        base.definition().providerContractVersion(),
                        base.definition().dialectVersion(),
                        source),
                base.contextSchema(),
                policy,
                base.expectedResultType());
    }

    private static PublishedExpressionPlan planFor(
            ExpressionCompileRequest request,
            String canonicalSource) {
        ExpressionDigestService digests = new ExpressionDigestService();
        ExpressionDefinition definition = new ExpressionDefinition(
                request.definition().providerCode(),
                request.definition().providerContractVersion(),
                request.definition().dialectVersion(),
                canonicalSource);
        return new PublishedExpressionPlan(
                definition,
                request.contextSchema(),
                request.policy(),
                "5.4.4",
                "AVIATOR_SAFE_V1",
                digests.normalizedExpressionDigest(canonicalSource),
                digests.functionRegistryDigest(request.policy().allowedFunctions()),
                digests.contextSchemaDigest(request.contextSchema()),
                digests.policyDigest(request.policy()),
                request.expectedResultType());
    }

    private static ExpressionHardLimits limits(
            Duration compileDeadline,
            Duration evaluationDeadline) {
        ExpressionHardLimits maximum = ExpressionHardLimits.defaults();
        return new ExpressionHardLimits(
                maximum.sourceBytes(), maximum.tokenCount(), maximum.astNodes(), maximum.astDepth(),
                maximum.contextBytes(), maximum.contextDepth(), maximum.collectionEntries(),
                maximum.stringBytes(), maximum.aviatorLoopCount(), maximum.aviatorTimeout(),
                evaluationDeadline, compileDeadline);
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
