package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionRouteReferenceTest {

    @Test
    void appScopedRouteRequiresExplicitPositiveAppId() {
        assertThat(ManagedFunctionRouteReference.app(7L))
                .isEqualTo(new ManagedFunctionRouteReference(MetadataScope.APP, 7L));

        assertThatThrownBy(() -> ManagedFunctionRouteReference.app(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Explicit GLOBAL, APP/app or TENANT/app/tenant owner required");
        assertThatThrownBy(() -> ManagedFunctionRouteReference.app(0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Explicit GLOBAL, APP/app or TENANT/app/tenant owner required");
    }

    @Test
    void globalRouteRejectsAccidentalAppFallback() {
        assertThat(ManagedFunctionRouteReference.global())
                .isEqualTo(new ManagedFunctionRouteReference(MetadataScope.GLOBAL, null));

        assertThatThrownBy(() -> new ManagedFunctionRouteReference(MetadataScope.GLOBAL, 1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Explicit GLOBAL, APP/app or TENANT/app/tenant owner required");
    }
}
