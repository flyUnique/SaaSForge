package io.saasforge.expression.application;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.port.ExpressionPlanCache;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class DefaultExpressionCompiler implements ExpressionCompiler {
    private final ExpressionEngineRegistry registry;
    private final ExpressionPlanCache cache;
    private final BoundedExpressionExecutor compileExecutor;
    private final ExpressionMetrics metrics;

    public DefaultExpressionCompiler(
            ExpressionEngineRegistry registry,
            ExpressionPlanCache cache,
            BoundedExpressionExecutor compileExecutor,
            ExpressionMetrics metrics) {
        this.registry = Objects.requireNonNull(registry);
        this.cache = Objects.requireNonNull(cache);
        this.compileExecutor = Objects.requireNonNull(compileExecutor);
        this.metrics = Objects.requireNonNull(metrics);
    }

    @Override
    public PublishedExpressionPlan compile(ExpressionCompileRequest request) {
        return compileInternal(request, CacheMode.CACHED);
    }

    @Override
    public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) {
        return compileInternal(request, CacheMode.BYPASS);
    }

    private PublishedExpressionPlan compileInternal(
            ExpressionCompileRequest request,
            CacheMode cacheMode) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(cacheMode, "cacheMode");
        long started = System.nanoTime();
        PublishedExpressionPlan returnedPlan = null;
        try {
            ExpressionProviderCoordinates coordinates = coordinates(request);
            ExpressionEngineProvider provider = registry.require(coordinates);
            ExpressionProviderDescriptor descriptor = requireDescriptor(provider, coordinates);
            ExpressionCompilation compilation = compileExecutor.invoke(
                    () -> provider.compile(request), request.policy().hardLimits().compileDeadline());
            returnedPlan = validateCompilation(compilation, request, descriptor, coordinates);
            if (cacheMode == CacheMode.CACHED) {
                ExpressionPlanCacheKey key = key(request.identity(), returnedPlan);
                Optional<CompiledExpression> cached = cache.get(key);
                recordCache(returnedPlan, cached.isPresent()
                        ? ExpressionMetrics.CacheOutcome.HIT
                        : ExpressionMetrics.CacheOutcome.MISS);
                CompiledExpression selected = cache.getOrLoad(
                        key, compilation::compiledExpression);
                if (!matches(selected, returnedPlan, coordinates)) {
                    throw digestMismatch();
                }
            }
            recordCompile(returnedPlan, ExpressionMetrics.Outcome.SUCCESS,
                    ExpressionMetrics.Error.NONE, started);
            return returnedPlan;
        } catch (RuntimeException exception) {
            RuntimeException safe = safeCompilationFailure(exception);
            ExpressionMetrics.Error error = metricError(safe);
            if (returnedPlan != null) {
                recordCompile(returnedPlan, ExpressionMetrics.Outcome.FAILURE, error, started);
                recordRejected(returnedPlan, ExpressionMetrics.Phase.COMPILE, error);
            } else {
                recordCompile(request, ExpressionMetrics.Outcome.FAILURE, error, started);
                recordRejected(request, ExpressionMetrics.Phase.COMPILE, error);
            }
            throw safe;
        }
    }

    private enum CacheMode {
        CACHED,
        BYPASS
    }

    private static PublishedExpressionPlan validateCompilation(
            ExpressionCompilation compilation,
            ExpressionCompileRequest request,
            ExpressionProviderDescriptor descriptor,
            ExpressionProviderCoordinates expectedCoordinates) {
        if (compilation == null) {
            throw digestMismatch();
        }
        PublishedExpressionPlan plan = compilation.publishedPlan();
        if (plan == null
                || !expectedCoordinates.equals(coordinates(plan))
                || !request.contextSchema().equals(plan.contextSchemaSnapshot())
                || !request.policy().equals(plan.policySnapshot())
                || request.expectedResultType() != plan.resultType()
                || !descriptor.engineArtifactVersion().equals(plan.engineArtifactVersion())
                || !descriptor.securityProfileVersion().equals(plan.securityProfileVersion())
                || !matches(compilation.compiledExpression(), plan, expectedCoordinates)) {
            throw digestMismatch();
        }
        return plan;
    }

    static ExpressionProviderCoordinates coordinates(PublishedExpressionPlan plan) {
        return new ExpressionProviderCoordinates(
                plan.definition().providerCode(),
                plan.definition().providerContractVersion(),
                plan.definition().dialectVersion());
    }

    static ExpressionPlanCacheKey key(
            io.saasforge.expression.model.ExpressionPlanIdentity identity,
            PublishedExpressionPlan plan) {
        return new ExpressionPlanCacheKey(
                identity,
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

    static boolean matches(
            CompiledExpression compiled,
            PublishedExpressionPlan plan,
            ExpressionProviderCoordinates coordinates) {
        return compiled != null
                && coordinates.equals(compiled.coordinates())
                && plan.normalizedExpressionDigest().equals(compiled.normalizedExpressionDigest());
    }

    static ExpressionProviderDescriptor requireDescriptor(
            ExpressionEngineProvider provider,
            ExpressionProviderCoordinates coordinates) {
        ExpressionProviderDescriptor descriptor = Objects.requireNonNull(
                provider.descriptor(), "provider.descriptor()");
        if (!coordinates.equals(descriptor.coordinates())) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    "Expression provider coordinates changed");
        }
        return descriptor;
    }

    static ExpressionException digestMismatch() {
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH,
                "Expression plan declarations do not match the compiled plan");
    }

    private static RuntimeException safeCompilationFailure(RuntimeException exception) {
        if (exception instanceof ExpressionException) {
            return exception;
        }
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                "Expression compilation failed", List.of(), false, exception);
    }

    private static ExpressionProviderCoordinates coordinates(ExpressionCompileRequest request) {
        return new ExpressionProviderCoordinates(
                request.definition().providerCode(),
                request.definition().providerContractVersion(),
                request.definition().dialectVersion());
    }

    private void recordCompile(
            PublishedExpressionPlan plan,
            ExpressionMetrics.Outcome outcome,
            ExpressionMetrics.Error error,
            long started) {
        safeMetrics(() -> metrics.compile(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), outcome, error,
                Duration.ofNanos(Math.max(0L, System.nanoTime() - started))));
    }

    private void recordCompile(
            ExpressionCompileRequest request,
            ExpressionMetrics.Outcome outcome,
            ExpressionMetrics.Error error,
            long started) {
        safeMetrics(() -> metrics.compile(
                request.definition().providerCode(), request.definition().dialectVersion(),
                request.policy().securityProfileVersion(), outcome, error,
                Duration.ofNanos(Math.max(0L, System.nanoTime() - started))));
    }

    private void recordRejected(
            PublishedExpressionPlan plan,
            ExpressionMetrics.Phase phase,
            ExpressionMetrics.Error error) {
        safeMetrics(() -> metrics.rejected(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), phase, error));
    }

    private void recordRejected(
            ExpressionCompileRequest request,
            ExpressionMetrics.Phase phase,
            ExpressionMetrics.Error error) {
        safeMetrics(() -> metrics.rejected(
                request.definition().providerCode(), request.definition().dialectVersion(),
                request.policy().securityProfileVersion(), phase, error));
    }

    private void recordCache(PublishedExpressionPlan plan, ExpressionMetrics.CacheOutcome outcome) {
        safeMetrics(() -> metrics.cacheRequest(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), outcome));
    }

    static ExpressionMetrics.Error metricError(RuntimeException exception) {
        return exception instanceof ExpressionException expressionException
                ? ExpressionMetrics.Error.from(expressionException.code())
                : ExpressionMetrics.Error.EXPRESSION_INTERNAL_ERROR;
    }

    static void safeMetrics(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            // Observability must never change expression behavior.
        }
    }
}
