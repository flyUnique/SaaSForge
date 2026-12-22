package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Set;

public final class NotificationMetadataOwners {
    private NotificationMetadataOwners() { }
    public static MetadataOwner owner(MetadataScope scope, SecurityContext context) {
        var trusted = Objects.requireNonNull(context, "context");
        MetadataOwner.tenant(trusted.appId(), trusted.tenantId());
        return new MetadataOwner(scope, trusted.appId(), scope == MetadataScope.TENANT ? trusted.tenantId() : null)
                .requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT));
    }
}
