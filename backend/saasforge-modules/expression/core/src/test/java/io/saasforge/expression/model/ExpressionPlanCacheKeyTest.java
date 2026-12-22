package io.saasforge.expression.model;

import io.saasforge.expression.support.ExpressionTestFixtures;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExpressionPlanCacheKeyTest {

    @Test
    void includesEveryExecutionSemanticInCacheIdentity() {
        ExpressionPlanCacheKey base = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L));
        List<ExpressionPlanCacheKey> variants = ExpressionTestFixtures.eachSingleFieldChanged(base);

        assertThat(new HashSet<>(variants)).hasSize(variants.size());
        assertThat(variants).noneMatch(base::equals);
    }
}
