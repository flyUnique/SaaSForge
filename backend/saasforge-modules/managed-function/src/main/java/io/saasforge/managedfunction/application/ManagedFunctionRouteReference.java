package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import java.util.Objects;

public record ManagedFunctionRouteReference(MetadataScope scope, Long appId) {

    public ManagedFunctionRouteReference {
        new io.saasforge.metadata.MetadataOwner(scope, appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
    }

    public static ManagedFunctionRouteReference app(Long appId) {
        return new ManagedFunctionRouteReference(MetadataScope.APP, appId);
    }

    public static ManagedFunctionRouteReference global() {
        return new ManagedFunctionRouteReference(MetadataScope.GLOBAL, null);
    }
}
