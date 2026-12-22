package io.saasforge.iam.application;


import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.port.IamAccessInvalidationPort;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class IamAccessManagementService {

    private static final Logger log = LoggerFactory.getLogger(IamAccessManagementService.class);

    private final IamAccessRepository accessRepository;
    private final IamAccessInvalidationPort invalidationPort;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public IamAccessManagementService(
            IamAccessRepository accessRepository,
            IamAccessInvalidationPort invalidationPort
    ) {
        this(accessRepository, invalidationPort, MybatisPlusIdGenerator::nextId, Clock.systemUTC());
    }

    IamAccessManagementService(
            IamAccessRepository accessRepository,
            IamAccessInvalidationPort invalidationPort,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.accessRepository = Objects.requireNonNull(accessRepository, "accessRepository must not be null");
        this.invalidationPort = Objects.requireNonNull(invalidationPort, "invalidationPort must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public IamRole createRole(CreateRoleCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        IamRole role = new IamRole(
                command.tenantId(),
                nextId(),
                command.roleCode(),
                command.roleName(),
                command.userType(),
                IamRoleStatus.ACTIVE,
                command.description(),
                now,
                now
        );
        accessRepository.saveRole(role);
        log.info(
                "iamRoleCreated tenantId={} roleId={} userType={} status={} traceId={}",
                role.tenantId(),
                role.roleId(),
                role.userType(),
                role.status(),
                TraceContext.currentTraceId()
        );
        return role;
    }

    @Transactional
    public IamPermission createPermission(SecurityContext context, CreatePermissionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        MetadataMaintenanceActor actor = requirePermissionActor(context, command.tenantId(), command.appId(),
                command.metadataScope(), "iam:permission:create");
        Instant now = clock.instant();
        IamPermission permission = new IamPermission(
                command.tenantId(),
                command.appId(),
                command.metadataScope(),
                nextId(),
                command.permissionCode(),
                command.permissionName(),
                command.permissionType(),
                command.resourceCode(),
                command.actionCode(),
                IamPermissionStatus.ACTIVE,
                command.apiKeyEnabled(),
                command.apiKeyRiskLevel(),
                command.description(),
                now,
                now,
                actor,
                actor,
                0L
        );
        accessRepository.insertPermission(permission);
        log.info(
                "iamPermissionCreated tenantId={} permissionId={} permissionType={} apiKeyEnabled={} apiKeyRiskLevel={} status={} traceId={}",
                permission.tenantId(),
                permission.permissionId(),
                permission.permissionType(),
                permission.apiKeyEnabled(),
                permission.apiKeyRiskLevel(),
                permission.status(),
                TraceContext.currentTraceId()
        );
        return permission;
    }

    @Transactional
    public IamPermission updatePermission(SecurityContext context, UpdatePermissionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        MetadataMaintenanceActor actor = requirePermissionActor(context, command.tenantId(), command.appId(),
                MetadataScope.TENANT, "iam:permission:update");
        IamPermission existing = accessRepository.findPermissionById(
                        command.tenantId(), command.appId(), command.permissionId()
                )
                .orElseThrow(() -> new IllegalArgumentException("permission not found: " + command.permissionId()));
        if (existing.metadataScope() == MetadataScope.GLOBAL && !context.isSuperAdmin()
                || existing.appId() != null && !context.appId().equals(existing.appId())
                || existing.tenantId() != null && !context.tenantId().equals(existing.tenantId())) {
            throw new IllegalArgumentException("permission owner is outside the trusted management scope");
        }
        boolean apiKeyEnabled = nextApiKeyEnabled(existing, command);
        IamPermission permission = new IamPermission(
                existing.tenantId(),
                existing.appId(),
                existing.metadataScope(),
                existing.permissionId(),
                valueOrDefault(command.permissionCode(), existing.permissionCode()),
                valueOrDefault(command.permissionName(), existing.permissionName()),
                command.permissionType() == null ? existing.permissionType() : command.permissionType(),
                valueOrDefault(command.resourceCode(), existing.resourceCode()),
                valueOrDefault(command.actionCode(), existing.actionCode()),
                existing.status(),
                apiKeyEnabled,
                nextApiKeyRiskLevel(existing, command, apiKeyEnabled),
                command.description(),
                existing.createdAt(),
                clock.instant(),
                existing.createdBy(),
                actor,
                Math.addExact(existing.versionNo(), 1L)
        );
        if (samePermissionDefinition(existing, permission)) return existing;
        if (!accessRepository.updatePermission(permission, existing.versionNo())) {
            throw new org.springframework.dao.OptimisticLockingFailureException("permission was changed concurrently");
        }
        log.info(
                "iamPermissionUpdated tenantId={} permissionId={} permissionType={} apiKeyEnabled={} apiKeyRiskLevel={} status={} traceId={}",
                permission.tenantId(),
                permission.permissionId(),
                permission.permissionType(),
                permission.apiKeyEnabled(),
                permission.apiKeyRiskLevel(),
                permission.status(),
                TraceContext.currentTraceId()
        );
        return permission;
    }

    private static MetadataMaintenanceActor requirePermissionActor(SecurityContext context, Long tenantId, Long appId,
            MetadataScope scope, String permissionCode) {
        MetadataMaintenanceActor actor = MetadataMaintenanceActor.from(context);
        if (!context.hasPermission(permissionCode)) throw new IllegalArgumentException("permission management is not authorized");
        if (scope == MetadataScope.GLOBAL) {
            if (!context.isSuperAdmin() || tenantId != null || appId != null) {
                throw new IllegalArgumentException("GLOBAL permission management requires explicit administrator authority");
            }
        } else if (!context.appId().equals(appId) || scope == MetadataScope.TENANT && !context.tenantId().equals(tenantId)) {
            throw new IllegalArgumentException("permission command scope does not match its trusted context");
        }
        return actor;
    }

    private static boolean samePermissionDefinition(IamPermission left, IamPermission right) {
        return left.permissionCode().equals(right.permissionCode()) && left.permissionName().equals(right.permissionName())
                && left.permissionType() == right.permissionType() && left.resourceCode().equals(right.resourceCode())
                && left.actionCode().equals(right.actionCode()) && left.status() == right.status()
                && left.apiKeyEnabled() == right.apiKeyEnabled() && left.apiKeyRiskLevel() == right.apiKeyRiskLevel()
                && Objects.equals(left.description(), right.description());
    }

    @Transactional
    public void replaceRolePermissions(ReplaceRolePermissionsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        accessRepository.lockRoleById(command.tenantId(), command.roleId())
                .orElseThrow(() -> new IllegalArgumentException("role not found: " + command.roleId()));
        List<IamRolePermissionGrant> grants = command.permissionIds().stream()
                .distinct()
                .map(permissionId -> rolePermissionGrant(
                        command.tenantId(), command.appId(), command.roleId(), permissionId
                ))
                .toList();
        accessRepository.replaceRolePermissions(command.tenantId(), command.roleId(), grants);
        invalidationPort.invalidateRole(command.tenantId(), command.roleId());
        log.info(
                "iamRolePermissionsReplaced tenantId={} roleId={} permissionCount={} traceId={}",
                command.tenantId(),
                command.roleId(),
                grants.size(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void replaceRoleDataScopes(SecurityContext context, ReplaceRoleDataScopesCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        var source = IamScopeChangeSource.user(context, command.tenantId(),
                IamScopeChangeSource.Origin.ROLE_MAINTENANCE, clock.instant());
        accessRepository.lockRoleById(command.tenantId(), command.roleId())
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(command.roleId()));
        Set<Long> current = Set.copyOf(accessRepository.findRoleDataScopeIds(command.tenantId(), command.roleId()));
        if (!current.equals(Set.copyOf(command.expectedDataScopeIds()))) {
            throw IamAccessOperationException.roleDataScopesChanged();
        }
        Map<Long, IamDataScope> scopeById = accessRepository.findDataScopes(command.tenantId()).stream()
                .collect(Collectors.toMap(
                        IamDataScope::dataScopeId,
                        scope -> scope,
                        (first, second) -> first,
                        LinkedHashMap::new
                ));
        List<IamDataScope> scopes = command.dataScopeIds().stream()
                .distinct()
                .map(dataScopeId -> Optional.ofNullable(scopeById.get(dataScopeId))
                        .orElseThrow(() -> IamAccessOperationException.dataScopeNotFound(dataScopeId)))
                .toList();
        IamRoleDataScopes.conflictingResource(scopes).ifPresent(resource -> {
            throw IamAccessOperationException.dataScopeResourceConflict(resource);
        });
        Set<Long> requested = Set.copyOf(command.dataScopeIds());
        if (current.equals(requested)) return;
        List<Long> removed = current.stream().filter(id -> !requested.contains(id)).toList();
        List<IamRoleDataScopeGrant> grants = scopes.stream()
                .filter(scope -> !current.contains(scope.dataScopeId()))
                .map(scope -> new IamRoleDataScopeGrant(
                        command.tenantId(), nextId(), command.roleId(), scope.dataScopeId(), source.actedAt()
                ))
                .toList();
        accessRepository.changeRoleDataScopes(command.tenantId(), command.roleId(), removed, grants, source);
        invalidationPort.invalidateRole(command.tenantId(), command.roleId());
        log.info(
                "iamRoleDataScopesChanged tenantId={} roleId={} added={} removed={} traceId={}",
                command.tenantId(),
                command.roleId(),
                grants.size(), removed.size(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void replaceUserRoles(ReplaceUserRolesCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamUser user = accessRepository.findUserById(command.tenantId(), command.userId())
                .orElseThrow(() -> IamAccessOperationException.employeeNotFound(command.userId()));
        List<IamRole> roles = command.roleIds().stream()
                .distinct()
                .map(roleId -> accessRepository.findRoleById(command.tenantId(), roleId)
                        .orElseThrow(() -> IamAccessOperationException.roleNotFound(roleId)))
                .toList();
        roles.forEach(role -> requireCompatibleUserType(role, user));
        Optional<IamRole> currentSuperAdmin = accessRepository
                .findRolesByUserId(command.tenantId(), command.userId()).stream()
                .filter(role -> "SUPER_ADMIN".equals(role.roleCode()))
                .findFirst();
        boolean retainsSuperAdmin = roles.stream().anyMatch(role -> "SUPER_ADMIN".equals(role.roleCode()));
        if (currentSuperAdmin.isPresent() && !retainsSuperAdmin) {
            IamRole superAdmin = currentSuperAdmin.orElseThrow();
            accessRepository.lockRoleById(command.tenantId(), superAdmin.roleId())
                    .orElseThrow(() -> IamAccessOperationException.roleNotFound(superAdmin.roleId()));
            if (accessRepository.countActiveUsersByRoleCode(command.tenantId(), "SUPER_ADMIN") <= 1) {
                throw IamAccessOperationException.lastSuperAdminRequired();
            }
        }
        List<IamUserRoleGrant> grants = roles.stream()
                .map(role -> new IamUserRoleGrant(
                        command.tenantId(), nextId(), command.userId(), role.roleId(), clock.instant()
                ))
                .toList();
        accessRepository.replaceUserRoles(command.tenantId(), command.userId(), grants);
        invalidationPort.invalidateUser(command.tenantId(), command.userId());
        log.info(
                "iamUserRolesReplaced tenantId={} userId={} roleCount={} traceId={}",
                command.tenantId(),
                command.userId(),
                grants.size(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void addRoleUsers(AddRoleUsersCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamRole role = accessRepository.findRoleById(command.tenantId(), command.roleId())
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(command.roleId()));
        List<Long> userIds = command.userIds().stream().distinct().toList();
        List<IamUser> users = userIds.stream()
                .map(userId -> accessRepository.findUserById(command.tenantId(), userId)
                        .orElseThrow(() -> IamAccessOperationException.employeeNotFound(userId)))
                .toList();
        users.forEach(user -> requireCompatibleUserType(role, user));
        List<IamUserRoleGrant> grants = users.stream()
                .map(user -> userRoleGrant(command.tenantId(), user.userId(), role.roleId()))
                .toList();
        if (grants.isEmpty()) {
            return;
        }
        List<IamUserRoleGrant> inserted = accessRepository.addUserRoles(grants);
        inserted.forEach(grant -> invalidationPort.invalidateUser(command.tenantId(), grant.userId()));
        log.info(
                "iamRoleUsersAdded tenantId={} roleId={} requestedCount={} insertedCount={} traceId={}",
                command.tenantId(),
                command.roleId(),
                userIds.size(),
                inserted.size(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void addUserRoleByCode(Long tenantId, Long userId, String roleCode) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        if (roleCode == null || roleCode.isBlank()) {
            throw new IllegalArgumentException("roleCode must not be blank");
        }
        IamRole role = accessRepository.findRoleByCode(tenantId, roleCode.trim())
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(null));
        addRoleUsers(new AddRoleUsersCommand(tenantId, role.roleId(), List.of(userId)));
    }

    @Transactional
    public void removeRoleUser(RemoveRoleUserCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamRole role = accessRepository.lockRoleById(command.tenantId(), command.roleId())
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(command.roleId()));
        if (!accessRepository.userHasRole(command.tenantId(), command.userId(), command.roleId())) {
            return;
        }
        if ("SUPER_ADMIN".equals(role.roleCode())
                && accessRepository.countActiveUsersByRoleCode(command.tenantId(), "SUPER_ADMIN") <= 1) {
            throw IamAccessOperationException.lastSuperAdminRequired();
        }
        accessRepository.removeUserRole(command.tenantId(), command.userId(), command.roleId());
        invalidationPort.invalidateUser(command.tenantId(), command.userId());
        log.info(
                "iamRoleUserRemoved tenantId={} roleId={} userId={} traceId={}",
                command.tenantId(),
                command.roleId(),
                command.userId(),
                TraceContext.currentTraceId()
        );
    }

    @Transactional
    public void deleteRole(SecurityContext context, DeleteRoleCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        IamRole role = accessRepository.lockRoleById(command.tenantId(), command.roleId())
                .orElseThrow(() -> IamAccessOperationException.roleNotFound(command.roleId()));
        if (accessRepository.countUserRoles(command.tenantId(), role.roleId()) > 0) {
            throw IamAccessOperationException.roleInUse(role.roleId());
        }
        accessRepository.deleteRole(command.tenantId(), role.roleId(), IamScopeChangeSource.user(context,
                command.tenantId(), IamScopeChangeSource.Origin.ROLE_DELETION, clock.instant()));
        invalidationPort.invalidateRole(command.tenantId(), role.roleId());
        log.info(
                "iamRoleDeleted tenantId={} roleId={} roleCode={} traceId={}",
                role.tenantId(),
                role.roleId(),
                role.roleCode(),
                TraceContext.currentTraceId()
        );
    }

    public List<IamRole> listRoles(Long tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return accessRepository.findRoles(tenantId);
    }

    public List<IamPermission> listPermissions(Long tenantId, Long appId, IamPermissionType permissionType) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        return accessRepository.findPermissions(tenantId, appId, permissionType);
    }

    private IamRolePermissionGrant rolePermissionGrant(
            Long tenantId,
            Long appId,
            Long roleId,
            Long permissionId
    ) {
        accessRepository.findPermissionById(tenantId, appId, permissionId)
                .orElseThrow(() -> new IllegalArgumentException("permission not found: " + permissionId));
        return new IamRolePermissionGrant(tenantId, nextId(), roleId, permissionId, clock.instant());
    }

    private IamUserRoleGrant userRoleGrant(Long tenantId, Long userId, Long roleId) {
        accessRepository.findRoleById(tenantId, roleId)
                .orElseThrow(() -> new IllegalArgumentException("role not found: " + roleId));
        return new IamUserRoleGrant(tenantId, nextId(), userId, roleId, clock.instant());
    }

    private static void requireCompatibleUserType(IamRole role, IamUser user) {
        if (user.userType() != role.userType()) {
            throw IamAccessOperationException.roleUserTypeMismatch(role.roleId(), user.userId());
        }
    }

    private static boolean nextApiKeyEnabled(IamPermission existing, UpdatePermissionCommand command) {
        if (command.apiKeyEnabled() != null) {
            return command.apiKeyEnabled();
        }
        if (command.apiKeyRiskLevel() != null) {
            return command.apiKeyRiskLevel() != IamApiKeyPermissionRiskLevel.FORBIDDEN;
        }
        return existing.apiKeyEnabled();
    }

    private static IamApiKeyPermissionRiskLevel nextApiKeyRiskLevel(
            IamPermission existing,
            UpdatePermissionCommand command,
            boolean apiKeyEnabled
    ) {
        if (command.apiKeyRiskLevel() != null) {
            return command.apiKeyRiskLevel();
        }
        if (!apiKeyEnabled) {
            return IamApiKeyPermissionRiskLevel.FORBIDDEN;
        }
        if (existing.apiKeyEnabled() && existing.apiKeyRiskLevel() != IamApiKeyPermissionRiskLevel.FORBIDDEN) {
            return existing.apiKeyRiskLevel();
        }
        return IamApiKeyPermissionRiskLevel.LOW;
    }

    private static String valueOrDefault(String value, String defaultValue) {
        return value == null ? defaultValue : value;
    }

    private Long nextId() {
        Long id = idSupplier.get();
        return Objects.requireNonNull(id, "generated id must not be null");
    }
}
