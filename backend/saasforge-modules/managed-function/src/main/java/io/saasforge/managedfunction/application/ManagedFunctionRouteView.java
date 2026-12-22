package io.saasforge.managedfunction.application;

import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record ManagedFunctionRouteView(
        MetadataScope scope,
        Long appId,
        String functionCode,
        String routeConfigVersion,
        Instant updatedAt,
        long versionNo,
        List<ManagedFunctionTargetSnapshot> targets
) {

    public ManagedFunctionRouteView {
        new io.saasforge.metadata.MetadataOwner(scope, appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
        targets = List.copyOf(targets);
    }

}
