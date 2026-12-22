package io.saasforge.expression.aviator.autoconfigure;

import io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache;
import io.saasforge.expression.adapter.metrics.NoopExpressionMetrics;
import io.saasforge.expression.aviator.adapter.metrics.MicrometerExpressionMetrics;
import io.saasforge.expression.aviator.provider.AviatorSafeV1Provider;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionMetrics;
import io.saasforge.expression.port.ExpressionPlanCache;
import io.saasforge.expression.registry.ExpressionEngineRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExpressionAutoConfigurationTest {

    @Test
    void assemblesExactProviderRuntimeWithoutSwitches() {
        context()
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AviatorSafeV1Provider.class);
                    assertThat(context).hasSingleBean(ExpressionEngineRegistry.class);
                    assertThat(context).hasSingleBean(ExpressionCompiler.class);
                    assertThat(context).hasSingleBean(ExpressionEvaluator.class);
                    assertThat(context).hasSingleBean(NoopExpressionMetrics.class);
                    assertThat(context.getBean(ExpressionEngineRegistry.class).require(
                            new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1")))
                            .isInstanceOf(AviatorSafeV1Provider.class);
                });
    }

    @Test
    void failsStartupWhenProviderSelfCheckFails() {
        context()
                .withBean(AviatorSafeV1Provider.class, ExpressionAutoConfigurationTest::failingProvider)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void selectsMicrometerMetricsWhenMeterRegistryIsAvailable() {
        context()
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ExpressionMetrics.class);
                    assertThat(context).hasSingleBean(MicrometerExpressionMetrics.class);
                });
    }

    @Test
    void preservesCustomRuntimeOverrides() {
        ExpressionPlanCache cache = mock(ExpressionPlanCache.class);
        ExpressionCompiler compiler = mock(ExpressionCompiler.class);
        ExpressionEvaluator evaluator = mock(ExpressionEvaluator.class);

        context()
                .withBean(ExpressionPlanCache.class, () -> cache)
                .withBean(ExpressionCompiler.class, () -> compiler)
                .withBean(ExpressionEvaluator.class, () -> evaluator)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).getBean(ExpressionPlanCache.class).isSameAs(cache);
                    assertThat(context).getBean(ExpressionCompiler.class).isSameAs(compiler);
                    assertThat(context).getBean(ExpressionEvaluator.class).isSameAs(evaluator);
                    assertThat(context).doesNotHaveBean(CaffeineExpressionPlanCache.class);
                });
    }

    @Test
    void failsStartupForDuplicateProviderCoordinates() {
        ExpressionEngineProvider duplicate = mock(ExpressionEngineProvider.class);
        when(duplicate.descriptor()).thenReturn(new ExpressionProviderDescriptor(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"),
                "OTHER_PROFILE", "1.0.0", java.util.Optional.empty(), testCapabilities()));

        context()
                .withBean("duplicateExpressionProvider", ExpressionEngineProvider.class, () -> duplicate)
                .run(context -> assertThat(context).hasFailed());
    }

    private static AviatorSafeV1Provider failingProvider() {
        AviatorSafeV1Provider provider = mock(AviatorSafeV1Provider.class);
        when(provider.descriptor()).thenReturn(new ExpressionProviderDescriptor(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"),
                "AVIATOR_SAFE_V1", "5.4.4", java.util.Optional.empty(), testCapabilities()));
        doThrow(new IllegalStateException("self-check failed")).when(provider).selfCheck();
        return provider;
    }

    private ApplicationContextRunner context() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                AviatorExpressionProviderAutoConfiguration.class,
                ExpressionRuntimeAutoConfiguration.class));
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
