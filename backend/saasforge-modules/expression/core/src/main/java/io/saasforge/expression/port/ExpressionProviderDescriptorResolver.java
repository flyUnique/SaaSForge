package io.saasforge.expression.port;

import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;

public interface ExpressionProviderDescriptorResolver {
    ExpressionProviderDescriptor requireDescriptor(ExpressionProviderCoordinates coordinates);
}
