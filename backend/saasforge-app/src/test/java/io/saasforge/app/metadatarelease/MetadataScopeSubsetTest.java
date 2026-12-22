package io.saasforge.app.metadatarelease;

import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.application.NotificationMetadataOwners;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataScopeSubsetTest {
    @Test
    void rejectsUnsupportedScopesBeforeResourceReadsOrWrites() {
        assertThatThrownBy(() -> new CachePolicyScope(MetadataScope.TENANT, 11L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ManagedFunctionRouteReference(MetadataScope.TENANT, 11L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ManagedFunctionRouteReference(MetadataScope.APP, 0L)).isInstanceOf(IllegalArgumentException.class);
        var context = mock(SecurityContext.class);
        when(context.appId()).thenReturn(11L);
        when(context.tenantId()).thenReturn(21L);
        assertThatThrownBy(() -> NotificationMetadataOwners.owner(MetadataScope.GLOBAL, context)).isInstanceOf(IllegalArgumentException.class);
    }
}
