package io.saasforge.metadatarelease.port.routing;

import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface RouteManagementAccess {
    void require(SecurityContext context, MetadataIdentity identity, Action action);
}
