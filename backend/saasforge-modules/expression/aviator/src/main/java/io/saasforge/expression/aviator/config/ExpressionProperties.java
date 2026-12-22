package io.saasforge.expression.aviator.config;

import io.saasforge.expression.adapter.cache.ExpressionCacheLimits;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties("saasforge.expression")
public record ExpressionProperties(
        @DefaultValue Cache cache,
        @DefaultValue Compile compile,
        @DefaultValue Evaluation evaluation
) {
    public ExpressionProperties {
        cache = Objects.requireNonNull(cache, "cache");
        compile = Objects.requireNonNull(compile, "compile");
        evaluation = Objects.requireNonNull(evaluation, "evaluation");
        cache.limits();
        compile.limits();
        evaluation.limits();
    }

    public record Cache(
            @DefaultValue("256") int maximumScopes,
            @DefaultValue("10000") int maximumEntries,
            @DefaultValue("500") int maximumPlansPerScope,
            @DefaultValue("8388608") long maximumWeightPerScope,
            @DefaultValue("262144") int maximumPlanWeight,
            @DefaultValue("30m") Duration expireAfterAccess
    ) {
        public ExpressionCacheLimits limits() {
            return new ExpressionCacheLimits(
                    maximumScopes, maximumEntries, maximumPlansPerScope,
                    maximumWeightPerScope, maximumPlanWeight, expireAfterAccess);
        }
    }

    public record Compile(
            @DefaultValue("2") int threads,
            @DefaultValue("32") int queueCapacity,
            @DefaultValue("200ms") Duration deadline
    ) {
        public ExpressionExecutionLimits limits() {
            return ExpressionExecutionLimits.requireCompileBounds(
                    new ExpressionExecutionLimits(threads, queueCapacity, deadline));
        }
    }

    public record Evaluation(
            Integer threads,
            @DefaultValue("256") int queueCapacity,
            @DefaultValue("100ms") Duration deadline
    ) {
        public Evaluation {
            threads = threads == null
                    ? ExpressionExecutionLimits.maximumEvaluationThreads()
                    : threads;
        }

        public ExpressionExecutionLimits limits() {
            return ExpressionExecutionLimits.requireEvaluationBounds(
                    new ExpressionExecutionLimits(threads, queueCapacity, deadline));
        }
    }
}
