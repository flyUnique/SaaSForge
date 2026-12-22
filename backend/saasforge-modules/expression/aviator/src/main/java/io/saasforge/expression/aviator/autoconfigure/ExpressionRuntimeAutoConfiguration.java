package io.saasforge.expression.aviator.autoconfigure;

import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.metrics.NoopExpressionMetrics;
import io.saasforge.expression.application.DefaultExpressionCompiler;
import io.saasforge.expression.application.DefaultExpressionEvaluator;
import io.saasforge.expression.application.ExpressionContextSanitizer;
import io.saasforge.expression.aviator.adapter.metrics.MicrometerExpressionMetrics;
import io.saasforge.expression.aviator.config.ExpressionProperties;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.port.ExpressionPlanCache;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.saasforge.expression.runtime.BoundedExpressionExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.List;

@AutoConfiguration(after = AviatorExpressionProviderAutoConfiguration.class)
@EnableConfigurationProperties(ExpressionProperties.class)
public class ExpressionRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ExpressionEngineRegistry expressionEngineRegistry(
            ObjectProvider<ExpressionEngineProvider> providers) {
        List<ExpressionEngineProvider> values = providers.orderedStream().toList();
        return ExpressionEngineRegistry.from(values);
    }

    @Bean
    @ConditionalOnMissingBean
    ExpressionMetrics expressionMetrics(ObjectProvider<MeterRegistry> meterRegistries) {
        MeterRegistry registry = meterRegistries.getIfAvailable();
        return registry == null
                ? new NoopExpressionMetrics()
                : new MicrometerExpressionMetrics(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    ExpressionPlanCache expressionPlanCache(ExpressionProperties properties) {
        return new CaffeineExpressionPlanCache(properties.cache().limits());
    }

    @Bean(name = "expressionCompileExecutor", destroyMethod = "close")
    @ConditionalOnMissingBean(name = "expressionCompileExecutor")
    BoundedExpressionExecutor expressionCompileExecutor(ExpressionProperties properties) {
        return BoundedExpressionExecutor.compile(properties.compile().limits());
    }

    @Bean(name = "expressionEvaluationExecutor", destroyMethod = "close")
    @ConditionalOnMissingBean(name = "expressionEvaluationExecutor")
    BoundedExpressionExecutor expressionEvaluationExecutor(ExpressionProperties properties) {
        return BoundedExpressionExecutor.evaluation(properties.evaluation().limits());
    }

    @Bean
    @ConditionalOnMissingBean
    ExpressionContextSanitizer expressionContextSanitizer() {
        return new ExpressionContextSanitizer();
    }

    @Bean
    @ConditionalOnMissingBean
    ExpressionCompiler expressionCompiler(
            ExpressionEngineRegistry registry,
            ExpressionPlanCache cache,
            @Qualifier("expressionCompileExecutor") BoundedExpressionExecutor compileExecutor,
            ExpressionMetrics metrics) {
        return new DefaultExpressionCompiler(registry, cache, compileExecutor, metrics);
    }

    @Bean
    @ConditionalOnMissingBean
    ExpressionEvaluator expressionEvaluator(
            ExpressionEngineRegistry registry,
            ExpressionPlanCache cache,
            ExpressionContextSanitizer sanitizer,
            @Qualifier("expressionCompileExecutor") BoundedExpressionExecutor compileExecutor,
            @Qualifier("expressionEvaluationExecutor") BoundedExpressionExecutor evaluationExecutor,
            ExpressionMetrics metrics) {
        return new DefaultExpressionEvaluator(
                registry, cache, sanitizer, compileExecutor, evaluationExecutor, metrics);
    }
}
