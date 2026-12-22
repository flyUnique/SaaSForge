package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.metadata.MetadataScope;

import java.util.List;
import java.util.Optional;

public interface ManagedFunctionRouteRepository {

    /** Returns the effective route for the app: global route wins, then the app-scoped route. */
    Optional<ManagedFunctionRouteView> findByAppIdAndFunctionCode(long appId, String functionCode);

    /**
     * Lists effective routes visible from the app. When a global route and an app route share
     * the same functionCode, the global route is returned.
     */
    List<ManagedFunctionRouteView> listByAppId(long appId);

    /** insert when absent; return existing if unique conflict */
    ManagedFunctionRouteView insertIfAbsent(ManagedFunctionRouteView route, Long actorUserId);

    /**
     * replace targets + bump version under optimistic lock.
     * {@code route.functionCode()} is the desired code after update and may differ from
     * {@code currentFunctionCode} to rename the route.
     */
    ManagedFunctionRouteView replace(
            ManagedFunctionRouteView route,
            MetadataScope currentScope,
            Long currentAppId,
            String currentFunctionCode,
            long expectedVersionNo,
            Long actorUserId
    );

    default ManagedFunctionRouteView replace(
            ManagedFunctionRouteView route,
            String currentFunctionCode,
            long expectedVersionNo,
            Long actorUserId
    ) {
        return replace(route, route.scope(), route.appId(), currentFunctionCode, expectedVersionNo, actorUserId);
    }

    /** hard-delete route (targets cascade) under optimistic lock */
    void delete(MetadataScope scope, Long appId, String functionCode, long expectedVersionNo);

}
