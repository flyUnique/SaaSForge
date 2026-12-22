package io.saasforge.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionScopeTest {
    @Test
    void appExecutionRequiresPositiveAppAndTenantWhilePlatformRequiresPlatformTenantAndNoApp() {
        assertThatCode(() -> ExecutionScope.APP.validate(10L, 11L)).doesNotThrowAnyException();
        assertThatCode(() -> ExecutionScope.APP.validate(10L, 22L)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ExecutionScope.APP.validate(10L, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ExecutionScope.APP.validate(10L, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExecutionScope.APP.validate(null, 11L)).isInstanceOf(NullPointerException.class);
        assertThatCode(() -> ExecutionScope.PLATFORM.validate(TenantIds.DEFAULT_PLATFORM_TENANT_ID, null))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> ExecutionScope.PLATFORM.validate(10L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExecutionScope.PLATFORM.validate(TenantIds.DEFAULT_PLATFORM_TENANT_ID, 11L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
