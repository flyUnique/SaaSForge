package io.saasforge.expression.registry;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.support.ExpressionTestFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionEngineRegistryTest {

    @Test
    void resolvesOnlyExactProviderCoordinatesAndRejectsDuplicates() {
        ExpressionEngineProvider provider =
                ExpressionTestFixtures.provider("AVIATOR", "1", "SAFE_V1");
        ExpressionEngineRegistry registry = ExpressionEngineRegistry.from(List.of(provider));

        assertThat(registry.require(new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1")))
                .isSameAs(provider);
        ExpressionProviderDescriptor descriptor = registry.requireDescriptor(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"));
        assertThat(descriptor).isEqualTo(provider.descriptor());
        assertThat(descriptor).isNotInstanceOf(ExpressionEngineProvider.class);
        assertThatThrownBy(() -> registry.require(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V2")))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
        assertThatThrownBy(() -> registry.requireDescriptor(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V2")))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
        assertThatThrownBy(() -> ExpressionEngineRegistry.from(List.of(provider, provider)))
                .isInstanceOf(IllegalStateException.class);
    }
}
