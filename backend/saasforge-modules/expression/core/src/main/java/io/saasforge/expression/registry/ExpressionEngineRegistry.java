package io.saasforge.expression.registry;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ExpressionEngineRegistry implements ExpressionProviderDescriptorResolver {
    private final Map<ExpressionProviderCoordinates, ExpressionEngineProvider> providers;
    private final Map<ExpressionProviderCoordinates, ExpressionProviderDescriptor> descriptors;

    private ExpressionEngineRegistry(
            Map<ExpressionProviderCoordinates, ExpressionEngineProvider> providers,
            Map<ExpressionProviderCoordinates, ExpressionProviderDescriptor> descriptors) {
        this.providers = Map.copyOf(providers);
        this.descriptors = Map.copyOf(descriptors);
    }

    public static ExpressionEngineRegistry from(List<ExpressionEngineProvider> providers) {
        Objects.requireNonNull(providers, "providers");
        Map<ExpressionProviderCoordinates, ExpressionEngineProvider> byCoordinates = new LinkedHashMap<>();
        Map<ExpressionProviderCoordinates, ExpressionProviderDescriptor> descriptors = new LinkedHashMap<>();
        for (ExpressionEngineProvider provider : providers) {
            ExpressionEngineProvider requiredProvider = Objects.requireNonNull(provider, "provider");
            ExpressionProviderDescriptor descriptor = Objects.requireNonNull(
                    requiredProvider.descriptor(), "provider.descriptor()");
            ExpressionProviderCoordinates coordinates = descriptor.coordinates();
            if (byCoordinates.putIfAbsent(coordinates, requiredProvider) != null) {
                throw new IllegalStateException("Duplicate expression engine provider coordinates");
            }
            descriptors.put(coordinates, descriptor);
        }
        return new ExpressionEngineRegistry(byCoordinates, descriptors);
    }

    public ExpressionEngineProvider require(ExpressionProviderCoordinates coordinates) {
        ExpressionEngineProvider provider = providers.get(Objects.requireNonNull(coordinates, "coordinates"));
        if (provider == null) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    "Expression provider is unavailable");
        }
        return provider;
    }

    @Override
    public ExpressionProviderDescriptor requireDescriptor(
            ExpressionProviderCoordinates coordinates) {
        ExpressionProviderDescriptor descriptor = descriptors.get(
                Objects.requireNonNull(coordinates, "coordinates"));
        if (descriptor == null) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    "Expression provider is unavailable");
        }
        return descriptor;
    }
}
