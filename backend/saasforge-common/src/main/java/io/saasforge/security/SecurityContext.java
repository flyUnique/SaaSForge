package io.saasforge.security;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record SecurityContext(
        TenantContext tenantContext,
        AppContext appContext,
        Set<Long> tenantIds,
        SecurityActor actor,
        Set<String> roleCodes,
        Set<String> permissionCodes,
        List<SecurityDataScope> dataScopes,
        Long primaryOrgId,
        Set<Long> orgIds,
        Set<Long> positionIds,
        String traceId,
        AuthenticationMethod authMethod,
        Long sessionId,
        String executionReference
) {
    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            String traceId
    ) {
        this(
                tenantContext,
                appContext,
                defaultTenantIds(tenantContext),
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                null,
                Set.of(),
                Set.of(),
                traceId,
                AuthenticationMethod.BEARER,
                null,
                null
        );
    }

    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId
    ) {
        this(
                tenantContext,
                appContext,
                defaultTenantIds(tenantContext),
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                AuthenticationMethod.BEARER,
                null,
                null
        );
    }

    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId,
            AuthenticationMethod authMethod
    ) {
        this(
                tenantContext,
                appContext,
                defaultTenantIds(tenantContext),
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                authMethod,
                null,
                null
        );
    }

    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            Set<Long> tenantIds,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId
    ) {
        this(
                tenantContext,
                appContext,
                tenantIds,
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                AuthenticationMethod.BEARER,
                null,
                null
        );
    }

    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            Set<Long> tenantIds,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId,
            AuthenticationMethod authMethod
    ) {
        this(
                tenantContext,
                appContext,
                tenantIds,
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                authMethod,
                null,
                null
        );
    }

    public SecurityContext(
            TenantContext tenantContext,
            AppContext appContext,
            Set<Long> tenantIds,
            SecurityActor actor,
            Set<String> roleCodes,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes,
            Long primaryOrgId,
            Set<Long> orgIds,
            Set<Long> positionIds,
            String traceId,
            AuthenticationMethod authMethod,
            Long sessionId
    ) {
        this(
                tenantContext,
                appContext,
                tenantIds,
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                authMethod,
                sessionId,
                null
        );
    }

    public SecurityContext {
        Objects.requireNonNull(tenantContext, "tenantContext must not be null");
        Objects.requireNonNull(appContext, "appContext must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(authMethod, "authMethod must not be null");
        tenantIds = immutableTenantIds(tenantIds, tenantContext.tenantId());
        roleCodes = immutableOrderedSet(roleCodes, "roleCodes must not be null");
        permissionCodes = immutableOrderedSet(permissionCodes, "permissionCodes must not be null");
        dataScopes = List.copyOf(Objects.requireNonNull(dataScopes, "dataScopes must not be null"));
        orgIds = immutableOrderedSet(orgIds, "orgIds must not be null");
        positionIds = immutableOrderedSet(positionIds, "positionIds must not be null");
        executionReference = normalizeExecutionReference(executionReference);
        if (authMethod == AuthenticationMethod.SYSTEM_EXECUTION) {
            if (actor.actorType() != PrincipalType.SYSTEM || actor.actorId() != null) {
                throw new IllegalArgumentException("system execution requires an unregistered system actor");
            }
            if (executionReference == null) {
                throw new IllegalArgumentException("system execution requires an execution reference");
            }
            if (roleCodes.contains(SecurityRoles.SUPER_ADMIN)) {
                throw new IllegalArgumentException("system execution cannot grant super admin");
            }
        }
        if ((actor.actorType() == PrincipalType.SYSTEM && actor.actorId() == null
                && authMethod != AuthenticationMethod.SYSTEM_EXECUTION)
                || (actor.actorType() == PrincipalType.ANONYMOUS && authMethod != AuthenticationMethod.ANONYMOUS)) {
            throw new IllegalArgumentException("unregistered actor requires its explicit execution authentication method");
        }
        if (authMethod == AuthenticationMethod.SHARE_LINK) {
            if (actor.actorType() != PrincipalType.GRANT
                    || actor.actorId() == null
                    || actor.actorId() <= 0) {
                throw new IllegalArgumentException("share link context requires the share link id");
            }
            if (roleCodes.contains(SecurityRoles.SUPER_ADMIN)) {
                throw new IllegalArgumentException("share link context cannot grant super admin");
            }
        }
        if (actor.actorType() == PrincipalType.ANONYMOUS && executionReference == null) {
            throw new IllegalArgumentException("anonymous actor requires a request source");
        }
    }

    public static SecurityContext systemExecution(
            TenantContext tenantContext,
            AppContext appContext,
            String traceId,
            String executionReference
    ) {
        return systemExecution(tenantContext, appContext, traceId, executionReference, Set.of(), List.of());
    }

    public static SecurityContext systemExecution(
            TenantContext tenantContext,
            AppContext appContext,
            String traceId,
            String executionReference,
            Set<String> permissionCodes
    ) {
        return systemExecution(tenantContext, appContext, traceId, executionReference, permissionCodes, List.of());
    }

    public static SecurityContext systemExecution(
            TenantContext tenantContext,
            AppContext appContext,
            String traceId,
            String executionReference,
            Set<String> permissionCodes,
            List<SecurityDataScope> dataScopes
    ) {
        return new SecurityContext(
                tenantContext,
                appContext,
                defaultTenantIds(tenantContext),
                SecurityActor.system(),
                Set.of(),
                permissionCodes == null ? Set.of() : permissionCodes,
                dataScopes == null ? List.of() : dataScopes,
                null,
                Set.of(),
                Set.of(),
                traceId,
                AuthenticationMethod.SYSTEM_EXECUTION,
                null,
                executionReference
        );
    }

    public static SecurityContext anonymousRequest(
            TenantContext tenantContext,
            AppContext appContext,
            String traceId,
            String requestSource,
            Set<String> permissionCodes
    ) {
        String source = requestSource == null || requestSource.isBlank() ? traceId : requestSource;
        return new SecurityContext(
                tenantContext,
                appContext,
                defaultTenantIds(tenantContext),
                SecurityActor.anonymous(),
                Set.of(),
                permissionCodes == null ? Set.of() : permissionCodes,
                List.of(),
                null,
                Set.of(),
                Set.of(),
                traceId,
                AuthenticationMethod.ANONYMOUS,
                null,
                source
        );
    }

    public Map<String, String> actorEventAttributes() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("executionScope", ExecutionScope.APP.name());
        values.put("tenantId", tenantId().toString());
        values.put("sourceAppId", appId().toString());
        values.put("sourceAppCode", appContext.appCode());
        values.put("sourceAppName", appContext.appName());
        values.put("sourceAppVersion", Long.toString(appContext.appVersion()));
        values.put("actorType", actor.actorType().name());
        Long actorId = actor.actorId();
        if (actorId != null) {
            values.put("actorId", actorId.toString());
            if (actor.displayName() != null) {
                values.put("actorName", actor.displayName());
            }
        } else if (executionReference != null) {
            values.put("executionReference", executionReference);
        }
        values.put("traceId", traceId == null ? "" : traceId);
        return values;
    }

    public boolean hasPermission(String permissionCode) {
        return permissionCode != null && (isSuperAdmin() || hasExplicitPermission(permissionCode));
    }

    /** Checks an explicit execution grant without widening a constrained context through its administrator role. */
    public boolean hasExplicitPermission(String permissionCode) {
        return permissionCode != null && permissionCodes.stream()
                .anyMatch(grantedPermission -> matchesPermission(grantedPermission, permissionCode));
    }

    public boolean isSuperAdmin() {
        if (authMethod == AuthenticationMethod.SYSTEM_EXECUTION
                || authMethod == AuthenticationMethod.SHARE_LINK
                || authMethod == AuthenticationMethod.ANONYMOUS) {
            return false;
        }
        return roleCodes.contains(SecurityRoles.SUPER_ADMIN);
    }

    public Long tenantId() {
        return tenantContext.tenantId();
    }

    public SecurityContext withSessionId(Long sessionId) {
        return new SecurityContext(
                tenantContext,
                appContext,
                tenantIds,
                actor,
                roleCodes,
                permissionCodes,
                dataScopes,
                primaryOrgId,
                orgIds,
                positionIds,
                traceId,
                authMethod,
                sessionId,
                executionReference
        );
    }

    public Long appId() {
        return appContext.appId();
    }

    public String appCode() {
        return appContext.appCode();
    }

    public boolean hasTenant(Long tenantId) {
        return tenantId != null && tenantIds.contains(tenantId);
    }

    public boolean isCurrentTenant(Long tenantId) {
        return tenantId != null && tenantContext.tenantId().equals(tenantId);
    }

    public boolean isSingleTenant() {
        return tenantIds.size() == 1;
    }

    public boolean isMultiTenant() {
        return tenantIds.size() > 1;
    }

    public boolean hasDataScope(String resourceCode, DataScopeType scopeType) {
        Objects.requireNonNull(scopeType, "scopeType must not be null");
        if (isSuperAdmin()) {
            return true;
        }
        return dataScopes.stream()
                .anyMatch(scope -> scope.resourceCode().equals(resourceCode)
                        && (scope.scopeType() == scopeType || scope.scopeType() == DataScopeType.ALL));
    }

    public boolean hasOrg(Long orgId) {
        return orgId != null && orgIds.contains(orgId);
    }

    public boolean hasPosition(Long positionId) {
        return positionId != null && positionIds.contains(positionId);
    }

    private static <T> Set<T> immutableOrderedSet(Set<T> values, String message) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Objects.requireNonNull(values, message)));
    }

    private static Set<Long> immutableTenantIds(Set<Long> values, Long currentTenantId) {
        LinkedHashSet<Long> ordered = new LinkedHashSet<>();
        ordered.add(currentTenantId);
        if (values != null) {
            values.stream()
                    .filter(Objects::nonNull)
                    .forEach(ordered::add);
        }
        return Collections.unmodifiableSet(ordered);
    }

    private static String normalizeExecutionReference(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > 200) {
            throw new IllegalArgumentException("executionReference must be at most 200 characters");
        }
        return normalized;
    }

    private static Set<Long> defaultTenantIds(TenantContext tenantContext) {
        if (tenantContext == null) {
            return Set.of();
        }
        return Set.of(tenantContext.tenantId());
    }

    private static boolean matchesPermission(String grantedPermission, String requiredPermission) {
        if ("*".equals(grantedPermission) || Objects.equals(grantedPermission, requiredPermission)) {
            return true;
        }
        if (grantedPermission == null || !grantedPermission.endsWith(":*")) {
            return false;
        }
        String prefix = grantedPermission.substring(0, grantedPermission.length() - 1);
        return requiredPermission != null && requiredPermission.startsWith(prefix);
    }
}
