package io.saasforge.managedfunction.adapter.persistence;

import io.saasforge.managedfunction.application.ManagedFunctionRouteConflictException;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class InMemoryManagedFunctionRouteRepository implements ManagedFunctionRouteRepository {

    private final ConcurrentMap<String, ManagedFunctionRouteView> routes = new ConcurrentHashMap<>();

    @Override
    public Optional<ManagedFunctionRouteView> findByAppIdAndFunctionCode(long appId, String functionCode) {
        String validatedFunctionCode = requireFunctionCode(functionCode);
        ManagedFunctionRouteView global = routes.get(globalKey(validatedFunctionCode));
        if (global != null) {
            return Optional.of(global);
        }
        return Optional.ofNullable(routes.get(appKey(appId, validatedFunctionCode)));
    }

    @Override
    public List<ManagedFunctionRouteView> listByAppId(long appId) {
        List<String> globalFunctionCodes = routes.values().stream()
                .filter(route -> route.scope() == MetadataScope.GLOBAL)
                .map(ManagedFunctionRouteView::functionCode)
                .toList();
        return routes.values().stream()
                .filter(route -> route.scope() == MetadataScope.GLOBAL
                        || (route.scope() == MetadataScope.APP
                        && route.appId() == appId
                        && !globalFunctionCodes.contains(route.functionCode())))
                .sorted(Comparator.comparing(ManagedFunctionRouteView::functionCode))
                .toList();
    }

    @Override
    public ManagedFunctionRouteView insertIfAbsent(ManagedFunctionRouteView route, Long actorUserId) {
        Objects.requireNonNull(route, "route");
        ManagedFunctionRouteView existing = routes.putIfAbsent(
                cacheKey(route.scope(), route.appId(), route.functionCode()),
                route
        );
        return existing == null ? route : existing;
    }

    @Override
    public ManagedFunctionRouteView replace(
            ManagedFunctionRouteView route,
            MetadataScope currentScope,
            Long currentAppId,
            String currentFunctionCode,
            long expectedVersionNo,
            Long actorUserId
    ) {
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(currentScope, "currentScope");
        Objects.requireNonNull(currentFunctionCode, "currentFunctionCode");
        String currentKey = cacheKey(currentScope, currentAppId, currentFunctionCode);
        String nextKey = cacheKey(route.scope(), route.appId(), route.functionCode());
        ManagedFunctionRouteView existing = routes.get(currentKey);
        if (existing == null || existing.versionNo() != expectedVersionNo) {
            throw new ManagedFunctionRouteConflictException(currentFunctionCode);
        }
        if (!currentKey.equals(nextKey) && routes.containsKey(nextKey)) {
            throw new ManagedFunctionRouteConflictException(route.functionCode());
        }
        ManagedFunctionRouteView updated = withVersionNo(route, expectedVersionNo + 1);
        routes.remove(currentKey);
        routes.put(nextKey, updated);
        return updated;
    }

    @Override
    public void delete(
            MetadataScope scope,
            Long appId,
            String functionCode,
            long expectedVersionNo
    ) {
        String key = cacheKey(scope, appId, functionCode);
        ManagedFunctionRouteView existing = routes.get(key);
        if (existing == null || existing.versionNo() != expectedVersionNo) {
            throw new ManagedFunctionRouteConflictException(functionCode);
        }
        routes.remove(key);
    }

    private static ManagedFunctionRouteView withVersionNo(
            ManagedFunctionRouteView route,
            long versionNo
    ) {
        return new ManagedFunctionRouteView(
                route.scope(),
                route.appId(),
                route.functionCode(),
                route.routeConfigVersion(),
                route.updatedAt(),
                versionNo,
                route.targets()
        );
    }

    private static String cacheKey(MetadataScope scope, Long appId, String functionCode) {
        Objects.requireNonNull(scope, "scope");
        return switch (scope) {
            case GLOBAL -> globalKey(functionCode);
            case TENANT -> throw new IllegalArgumentException("Managed function routes do not support TENANT scope");
            case APP -> {
                if (appId == null) {
                    throw new IllegalArgumentException("app scoped managed function route must have appId");
                }
                yield appKey(appId, functionCode);
            }
        };
    }

    private static String globalKey(String functionCode) {
        Objects.requireNonNull(functionCode, "functionCode");
        return MetadataScope.GLOBAL + "\0" + requireFunctionCode(functionCode);
    }

    private static String appKey(long appId, String functionCode) {
        Objects.requireNonNull(functionCode, "functionCode");
        return MetadataScope.APP + "\0" + appId + "\0" + requireFunctionCode(functionCode);
    }

    private static String requireFunctionCode(String functionCode) {
        if (functionCode == null || functionCode.isBlank()) {
            throw new IllegalArgumentException("functionCode must not be blank");
        }
        return functionCode;
    }
}
