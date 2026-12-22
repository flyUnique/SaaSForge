package io.saasforge.iam.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.menu.IamRolePermissionMenu;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamRolePermissionCatalog;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** One role grant set, edited through explicitly bounded menu catalogs. */
public class IamRoleMenuPermissionService {
    private final IamAccessRepository repository;
    private final IamRolePermissionCatalog catalog;
    private final IamAccessInvalidationPort invalidation;
    private final AuthorizationPort authorization;
    private final Clock clock;

    public IamRoleMenuPermissionService(IamAccessRepository repository, IamRolePermissionCatalog catalog,
            IamAccessInvalidationPort invalidation, AuthorizationPort authorization, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.catalog = Objects.requireNonNull(catalog);
        this.invalidation = Objects.requireNonNull(invalidation);
        this.authorization = Objects.requireNonNull(authorization);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(readOnly = true)
    public IamRoleMenuPermissionView read(SecurityContext context, Long roleId, IamPermissionArea area) {
        authorize(context, "iam:role:read", "iam:role");
        authorize(context, "iam:permission:read", "iam:permission");
        Objects.requireNonNull(area, "area must not be null");
        repository.findRoleById(context.tenantId(), roleId).orElseThrow(() -> IamAccessOperationException.roleNotFound(roleId));
        List<IamRolePermissionMenu> menus = catalog.menus(context, area);
        PermissionCatalog permissions = permissions(context, menus);
        Set<Long> existing = new LinkedHashSet<>(repository.findRolePermissionIds(context.tenantId(), roleId));
        Set<String> activeCodes = permissions.grantedCodes(existing, true);
        Set<String> allCodes = permissions.grantedCodes(existing, false);
        return new IamRoleMenuPermissionView(area, menus, permissions.effective(),
                permissions.effective().stream().filter(permission -> permission.status() == IamPermissionStatus.ACTIVE
                        ? activeCodes.contains(permission.permissionCode()) : allCodes.contains(permission.permissionCode()))
                        .map(IamPermission::permissionId).toList(),
                revision(context, roleId, area, menus, permissions, existing));
    }

    @Transactional
    public void replace(SecurityContext context, Long roleId, IamPermissionArea area, List<Long> permissionIds,
            String expectedRevision) {
        authorize(context, "iam:role:grant-permission", "iam:role");
        Objects.requireNonNull(area, "area must not be null");
        Set<Long> requested = new LinkedHashSet<>(List.copyOf(Objects.requireNonNull(permissionIds, "permissionIds")));
        repository.lockRoleById(context.tenantId(), roleId).orElseThrow(() -> IamAccessOperationException.roleNotFound(roleId));
        List<IamRolePermissionMenu> menus = catalog.menus(context, area);
        PermissionCatalog permissions = permissions(context, menus);
        Map<Long, IamPermission> allowed = permissions.effective().stream().collect(Collectors.toMap(IamPermission::permissionId, value -> value));
        Set<Long> existing = new LinkedHashSet<>(repository.findRolePermissionIds(context.tenantId(), roleId));
        Set<String> activeCodes = permissions.grantedCodes(existing, true);
        Set<String> allCodes = permissions.grantedCodes(existing, false);
        if (!revision(context, roleId, area, menus, permissions, existing).equals(expectedRevision)) {
            throw IamAccessOperationException.rolePermissionsChanged();
        }
        for (Long id : requested) {
            IamPermission permission = allowed.get(id);
            if (permission == null || permission.status() != IamPermissionStatus.ACTIVE && !allCodes.contains(permission.permissionCode())) {
                throw new IllegalArgumentException("permission is not editable in the selected menu area: " + id);
            }
        }
        Set<String> requestedCodes = requested.stream().map(allowed::get).map(IamPermission::permissionCode).collect(Collectors.toSet());
        Set<String> editableCodes = permissions.effective().stream().filter(permission -> permission.status() == IamPermissionStatus.ACTIVE)
                .map(IamPermission::permissionCode).collect(Collectors.toSet());
        List<Long> removed = permissions.visible().stream().filter(permission -> permission.status() == IamPermissionStatus.ACTIVE)
                .filter(permission -> editableCodes.contains(permission.permissionCode()) && !requestedCodes.contains(permission.permissionCode()))
                .map(IamPermission::permissionId).filter(existing::contains).toList();
        List<IamRolePermissionGrant> added = requested.stream().map(allowed::get)
                .filter(permission -> permission.status() == IamPermissionStatus.ACTIVE && !activeCodes.contains(permission.permissionCode()))
                .map(permission -> new IamRolePermissionGrant(context.tenantId(), MybatisPlusIdGenerator.nextId(), roleId, permission.permissionId(), clock.instant()))
                .toList();
        if (!removed.isEmpty()) repository.removeRolePermissions(context.tenantId(), roleId, removed);
        if (!added.isEmpty()) repository.addRolePermissions(added);
        if (!removed.isEmpty() || !added.isEmpty()) invalidation.invalidateRole(context.tenantId(), roleId);
    }

    // Include shared and shadowed grants for this area, but do not conflict with unrelated areas.
    private static String revision(SecurityContext context, Long roleId, IamPermissionArea area,
            List<IamRolePermissionMenu> menus, PermissionCatalog permissions, Set<Long> existing) {
        var fields = new ArrayList<>(List.of(context.tenantId().toString(), context.appId().toString(),
                roleId.toString(), area.name()));
        appendMenus(fields, menus);
        permissions.visible().stream().sorted(Comparator.comparing(IamPermission::permissionId))
                .forEach(permission -> fields.addAll(List.of(permission.permissionId().toString(),
                        permission.metadataScope().name(), permission.permissionCode(), permission.permissionName(),
                        permission.permissionType().name(), permission.resourceCode(), permission.status().name(),
                        Long.toString(permission.versionNo()), Boolean.toString(existing.contains(permission.permissionId())))));
        return Sha256Digests.framed(fields.toArray(String[]::new));
    }

    private static void appendMenus(List<String> fields, List<IamRolePermissionMenu> menus) {
        fields.add(Integer.toString(menus.size()));
        for (var menu : menus) {
            fields.addAll(List.of(menu.directoryName(), menu.menuKey(), menu.menuName()));
            fields.add(Integer.toString(menu.menuPermissionCodes().size()));
            fields.addAll(menu.menuPermissionCodes());
            fields.add(Integer.toString(menu.actionPermissionCodes().size()));
            fields.addAll(menu.actionPermissionCodes());
            appendMenus(fields, menu.children());
        }
    }

    private PermissionCatalog permissions(SecurityContext context, List<IamRolePermissionMenu> menus) {
        Set<String> resources = new LinkedHashSet<>();
        Set<String> exact = new LinkedHashSet<>();
        menus.forEach(menu -> collect(menu, resources, exact));
        Map<String, IamPermission> effective = new LinkedHashMap<>();
        List<IamPermission> visible = repository.findPermissions(context.tenantId(), context.appId(), null);
        for (IamPermission permission : visible) {
            effective.merge(permission.permissionCode(), permission,
                    (left, right) -> priority(right.metadataScope()) > priority(left.metadataScope()) ? right : left);
        }
        List<IamPermission> selected = effective.values().stream().filter(permission -> {
            boolean action = permission.permissionType() == IamPermissionType.API || permission.permissionType() == IamPermissionType.BUTTON;
            return resources.contains(permission.resourceCode()) && (action || permission.permissionType() == IamPermissionType.MENU)
                    || exact.contains(permission.permissionCode()) && action;
        }).toList();
        Set<String> codes = selected.stream().map(IamPermission::permissionCode).collect(Collectors.toSet());
        return new PermissionCatalog(selected, visible.stream().filter(permission -> codes.contains(permission.permissionCode())).toList());
    }

    private record PermissionCatalog(List<IamPermission> effective, List<IamPermission> visible) {
        Set<String> grantedCodes(Set<Long> existing, boolean activeOnly) {
            return visible.stream().filter(permission -> existing.contains(permission.permissionId()))
                    .filter(permission -> !activeOnly || permission.status() == IamPermissionStatus.ACTIVE)
                    .map(IamPermission::permissionCode).collect(Collectors.toSet());
        }
    }

    private static void collect(IamRolePermissionMenu menu, Set<String> resources, Set<String> exact) {
        if (menu.children().isEmpty()) {
            menu.menuPermissionCodes().forEach(code -> resources.add(code.substring(0, code.lastIndexOf(':'))));
        }
        exact.addAll(menu.actionPermissionCodes());
        exact.addAll(menu.menuPermissionCodes());
        menu.children().forEach(child -> collect(child, resources, exact));
    }

    private static int priority(MetadataScope scope) {
        return switch (scope) { case GLOBAL -> 0; case APP -> 1; case TENANT -> 2; };
    }

    private void authorize(SecurityContext context, String permission, String resource) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "IAM_MENU_GRANT_FORBIDDEN", "menu authorization requires a user session");
        }
        var decision = authorization.authorize(context, new AuthorizationRequest(permission, resource, DataScopeType.ALL, context.tenantId()));
        if (!decision.isAllowed()) throw new ApplicationException(ErrorType.FORBIDDEN, decision.errorCode(), decision.message());
    }
}
