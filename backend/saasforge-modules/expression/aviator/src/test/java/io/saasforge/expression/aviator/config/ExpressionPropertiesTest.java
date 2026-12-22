package io.saasforge.expression.aviator.config;

import io.saasforge.expression.aviator.autoconfigure.AviatorExpressionProviderAutoConfiguration;
import io.saasforge.expression.aviator.autoconfigure.ExpressionRuntimeAutoConfiguration;
import io.saasforge.expression.runtime.ExpressionExecutionLimits;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ExpressionPropertiesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "saasforge.expression.cache.maximum-scopes=257",
            "saasforge.expression.cache.maximum-entries=10001",
            "saasforge.expression.cache.maximum-plans-per-scope=501",
            "saasforge.expression.cache.maximum-weight-per-scope=16777217",
            "saasforge.expression.cache.maximum-plan-weight=262145",
            "saasforge.expression.cache.expire-after-access=31m",
            "saasforge.expression.compile.threads=3",
            "saasforge.expression.compile.queue-capacity=33",
            "saasforge.expression.evaluation.queue-capacity=257",
            "saasforge.expression.evaluation.deadline=101ms",
            "saasforge.expression.compile.deadline=201ms"
    })
    void rejectsConfigurationAboveCodeHardCaps(String property) {
        context().withPropertyValues(property)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsEvaluationThreadsAboveAvailableProcessorBound() {
        int invalid = ExpressionExecutionLimits.maximumEvaluationThreads() + 1;

        context().withPropertyValues(
                        "saasforge.expression.evaluation.threads=" + invalid)
                .run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AviatorExpressionProviderAutoConfiguration.class,
                ExpressionRuntimeAutoConfiguration.class));
    }
}
