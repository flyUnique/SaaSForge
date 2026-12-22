package io.saasforge.expression.application;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.port.ExpressionPlanCache;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public final class DefaultExpressionEvaluator implements ExpressionEvaluator {
    private final ExpressionEngineRegistry registry;
    private final ExpressionPlanCache cache;
    private final ExpressionContextSanitizer sanitizer;
    private final BoundedExpressionExecutor compileExecutor;
    private final BoundedExpressionExecutor evaluationExecutor;
    private final ExpressionMetrics metrics;
    private final ExpressionDigestService digests = new ExpressionDigestService();

    public DefaultExpressionEvaluator(
            ExpressionEngineRegistry registry,
            ExpressionPlanCache cache,
            ExpressionContextSanitizer sanitizer,
            BoundedExpressionExecutor compileExecutor,
            BoundedExpressionExecutor evaluationExecutor,
            ExpressionMetrics metrics) {
        this.registry = Objects.requireNonNull(registry);
        this.cache = Objects.requireNonNull(cache);
        this.sanitizer = Objects.requireNonNull(sanitizer);
        this.compileExecutor = Objects.requireNonNull(compileExecutor);
        this.evaluationExecutor = Objects.requireNonNull(evaluationExecutor);
        this.metrics = Objects.requireNonNull(metrics);
    }

    @Override
    public ExpressionEvaluationResult evaluate(
            PublishedExpressionPlan plan,
            ExpressionEvaluationRequest request) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(request, "request");
        validatePublishedDigests(plan);
        ExpressionProviderCoordinates coordinates = DefaultExpressionCompiler.coordinates(plan);
        ExpressionEngineProvider provider = registry.require(coordinates);
        ExpressionProviderDescriptor descriptor =
                DefaultExpressionCompiler.requireDescriptor(provider, coordinates);
        if (!plan.securityProfileVersion().equals(descriptor.securityProfileVersion())
                || !plan.engineArtifactVersion().equals(descriptor.engineArtifactVersion())) {
            throw DefaultExpressionCompiler.digestMismatch();
        }

        Map<String, Object> schemaSafeContext = sanitizer.sanitize(
                request.context(), plan.contextSchemaSnapshot());
        Map<String, Object> immutableContext = new ExpressionContextSanitizer(
                plan.policySnapshot().hardLimits(), digests)
                .sanitize(schemaSafeContext, plan.contextSchemaSnapshot());
        ExpressionEvaluationRequest immutableRequest =
                new ExpressionEvaluationRequest(request.identity(), immutableContext);
        ExpressionPlanCacheKey key = DefaultExpressionCompiler.key(request.identity(), plan);

        CompiledExpression compiled;
        if (cache.get(key).isPresent()) {
            recordCache(plan, ExpressionMetrics.CacheOutcome.HIT);
        } else {
            recordCache(plan, ExpressionMetrics.CacheOutcome.MISS);
        }
        try {
            compiled = cache.getOrLoad(key, () -> {
                CompiledExpression rehydrated = compileExecutor.invoke(
                        () -> provider.rehydrate(plan),
                        plan.policySnapshot().hardLimits().compileDeadline());
                validatePublishedDigests(plan);
                if (!DefaultExpressionCompiler.matches(rehydrated, plan, coordinates)) {
                    throw DefaultExpressionCompiler.digestMismatch();
                }
                return rehydrated;
            });
        } catch (RuntimeException exception) {
            recordCache(plan, ExpressionMetrics.CacheOutcome.LOAD_FAILURE);
            throw exception;
        }
        if (!DefaultExpressionCompiler.matches(compiled, plan, coordinates)) {
            throw DefaultExpressionCompiler.digestMismatch();
        }

        long started = System.nanoTime();
        try {
            ExpressionEvaluationResult result = evaluationExecutor.invoke(
                    () -> provider.evaluate(compiled, immutableRequest),
                    plan.policySnapshot().hardLimits().evaluationDeadline());
            if (result == null) {
                throw invalidResult();
            }
            requireResultType(plan.resultType(), result.value());
            recordEvaluation(plan, ExpressionMetrics.Outcome.SUCCESS,
                    ExpressionMetrics.Error.NONE, started);
            return result;
        } catch (RuntimeException exception) {
            ExpressionMetrics.Error error = DefaultExpressionCompiler.metricError(exception);
            recordEvaluation(plan, ExpressionMetrics.Outcome.FAILURE, error, started);
            recordRejected(plan, error);
            throw exception;
        }
    }

    private void validatePublishedDigests(PublishedExpressionPlan plan) {
        if (!plan.securityProfileVersion().equals(plan.policySnapshot().securityProfileVersion())
                || !plan.normalizedExpressionDigest().equals(
                digests.normalizedExpressionDigest(plan.definition().source()))
                || !plan.functionRegistryDigest().equals(
                digests.functionRegistryDigest(plan.policySnapshot().allowedFunctions()))
                || !plan.contextSchemaDigest().equals(
                digests.contextSchemaDigest(plan.contextSchemaSnapshot()))
                || !plan.policyDigest().equals(digests.policyDigest(plan.policySnapshot()))) {
            throw DefaultExpressionCompiler.digestMismatch();
        }
    }

    private static void requireResultType(ExpectedResultType expected, Object value) {
        boolean matches = switch (expected) {
            case BOOLEAN -> value instanceof Boolean;
            case NUMBER -> value instanceof BigDecimal;
            case STRING -> value instanceof String;
        };
        if (!matches) {
            throw invalidResult();
        }
    }

    private static ExpressionException invalidResult() {
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_RESULT_INVALID,
                "Expression result does not match the published result type");
    }

    private void recordEvaluation(
            PublishedExpressionPlan plan,
            ExpressionMetrics.Outcome outcome,
            ExpressionMetrics.Error error,
            long started) {
        DefaultExpressionCompiler.safeMetrics(() -> metrics.evaluate(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), outcome, error,
                Duration.ofNanos(Math.max(0L, System.nanoTime() - started))));
    }

    private void recordRejected(PublishedExpressionPlan plan, ExpressionMetrics.Error error) {
        DefaultExpressionCompiler.safeMetrics(() -> metrics.rejected(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), ExpressionMetrics.Phase.EVALUATE, error));
    }

    private void recordCache(PublishedExpressionPlan plan, ExpressionMetrics.CacheOutcome outcome) {
        DefaultExpressionCompiler.safeMetrics(() -> metrics.cacheRequest(
                plan.definition().providerCode(), plan.definition().dialectVersion(),
                plan.securityProfileVersion(), outcome));
    }
}
