package io.saasforge.expression.port;

import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;

import java.util.Optional;
import java.util.function.Supplier;

public interface ExpressionPlanCache {
    Optional<CompiledExpression> get(ExpressionPlanCacheKey key);

    CompiledExpression getOrLoad(
            ExpressionPlanCacheKey key,
            Supplier<CompiledExpression> loader
    );

    void put(ExpressionPlanCacheKey key, CompiledExpression plan);

    void invalidateIdentity(ExpressionPlanIdentity identity);

    void invalidateProvider(
            ExpressionProviderCoordinates coordinates,
            String profile,
            String artifact);
}
