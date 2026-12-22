package io.saasforge.expression.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionScopeKeyTest {

    @Test
    void enforcesGlobalAppAndTenantIdentityWithoutWorkflowTypes() {
        assertThat(ExpressionScopeKey.global())
                .isEqualTo(new ExpressionScopeKey.Global());
        assertThat(ExpressionScopeKey.app(11L))
                .isEqualTo(new ExpressionScopeKey.App(11L));
        assertThat(ExpressionScopeKey.tenant(11L, 22L))
                .isEqualTo(new ExpressionScopeKey.Tenant(11L, 22L));

        assertThatThrownBy(() -> ExpressionScopeKey.app(0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionScopeKey.App(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExpressionScopeKey.tenant(11L, 0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionScopeKey.Tenant(null, 22L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
