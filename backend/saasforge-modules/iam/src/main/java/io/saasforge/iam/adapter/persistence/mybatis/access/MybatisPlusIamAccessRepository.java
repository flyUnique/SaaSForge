package io.saasforge.iam.adapter.persistence.mybatis.access;


import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberEntity;
import io.saasforge.iam.adapter.persistence.mybatis.organization.IamOrgMemberMapper;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionEntity;
import io.saasforge.iam.adapter.persistence.mybatis.permission.IamPermissionMapper;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleEntity;
import io.saasforge.iam.adapter.persistence.mybatis.role.IamRoleMapper;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeEntity;
import io.saasforge.iam.adapter.persistence.mybatis.scope.IamDataScopeMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserEntityConverter;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.application.IamRoleUserPage;
import io.saasforge.iam.application.IamRoleUserQuery;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamDataScopeGrant;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;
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
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.security.DataScopeType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class MybatisPlusIamAccessRepository implements IamAccessRepository {

    private final IamUserMapper userMapper;
    private final IamUserRoleMapper userRoleMapper;
    private final IamRoleMapper roleMapper;
    private final IamPermissionMapper permissionMapper;
    private final IamRolePermissionMapper rolePermissionMapper;
    private final IamDataScopeMapper dataScopeMapper;
    private final IamRoleDataScopeMapper roleDataScopeMapper;
    private final IamRoleUserQueryMapper roleUserQueryMapper;
    private final IamOrgMemberMapper orgMemberMapper;
    private final IamUserEntityConverter userConverter;

    public MybatisPlusIamAccessRepository(
            IamUserMapper userMapper,
            IamUserRoleMapper userRoleMapper,
            IamRoleMapper roleMapper,
            IamPermissionMapper permissionMapper,
            IamRolePermissionMapper rolePermissionMapper,
            IamDataScopeMapper dataScopeMapper,
            IamRoleDataScopeMapper roleDataScopeMapper,
            IamRoleUserQueryMapper roleUserQueryMapper,
            IamOrgMemberMapper orgMemberMapper
    ) {
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper must not be null");
        this.userRoleMapper = Objects.requireNonNull(userRoleMapper, "userRoleMapper must not be null");
        this.roleMapper = Objects.requireNonNull(roleMapper, "roleMapper must not be null");
        this.permissionMapper = Objects.requireNonNull(permissionMapper, "permissionMapper must not be null");
        this.rolePermissionMapper = Objects.requireNonNull(rolePermissionMapper, "rolePermissionMapper must not be null");
        this.dataScopeMapper = Objects.requireNonNull(dataScopeMapper, "dataScopeMapper must not be null");
        this.roleDataScopeMapper = Objects.requireNonNull(roleDataScopeMapper, "roleDataScopeMapper must not be null");
        this.roleUserQueryMapper = Objects.requireNonNull(roleUserQueryMapper, "roleUserQueryMapper must not be null");
        this.orgMemberMapper = Objects.requireNonNull(orgMemberMapper, "orgMemberMapper must not be null");
        this.userConverter = new IamUserEntityConverter();
    }

    @Override
    public IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        IamUser user = Optional.ofNullable(userMapper.selectById(userId))
                .map(userConverter::toDomain)
                .orElseThrow(() -> new IllegalStateException("user not found: " + userId));

        return findAccessProfile(tenantId, user, appId);
    }

    @Override
    public IamAccessProfile findAccessProfile(Long tenantId, IamUser user, Long appId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(user, "user must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Long userId = user.userId();
        Set<String> roleCodes = new LinkedHashSet<>();
        Set<String> permissionCodes = new LinkedHashSet<>();
        Set<IamDataScopeGrant> dataScopes = new LinkedHashSet<>();
        for (var fact : roleMapper.selectAccessFacts(tenantId, userId, appId)) {
            switch (fact.kind()) {
                case ROLE -> roleCodes.add(fact.code());
                case PERMISSION -> permissionCodes.add(fact.code());
                case SCOPE -> dataScopes.add(new IamDataScopeGrant(
                        fact.code(), DataScopeType.valueOf(fact.scopeType()), fact.bindingId()));
            }
        }

        List<IamOrgMemberEntity> orgMembers = orgMemberMapper.selectList(eqOrgMemberUserId(tenantId, userId)).stream()
                .filter(member -> isActive(member.getStatus()))
                .toList();
        Set<Long> orgIds = orgMembers.stream()
                .map(IamOrgMemberEntity::getOrgId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> positionIds = orgMembers.stream()
                .map(IamOrgMemberEntity::getPositionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        return new IamAccessProfile(
                user,
                roleCodes,
                permissionCodes,
                List.copyOf(dataScopes),
                primaryOrgId(orgMembers),
                orgIds,
                positionIds
        );
    }

    @Override
    public void saveRole(IamRole role) {
        MybatisPlusRepositorySupport.upsertById(roleMapper, toRoleEntity(role));
    }

    @Override
    public void insertPermission(IamPermission permission) {
        if (permission.versionNo() != 0
                || !permission.createdBy().equals(permission.updatedBy()) || !permission.createdAt().equals(permission.updatedAt())) {
            throw new IllegalArgumentException("new permission requires creation facts and initial counter");
        }
        if (permissionMapper.insertAudited(toPermissionEntity(permission)) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("permission insertion failed");
        }
    }

    @Override
    public boolean updatePermission(IamPermission permission, long expectedVersionNo) {
        if (expectedVersionNo < 0 || permission.versionNo() != Math.addExact(expectedVersionNo, 1L)) {
            throw new IllegalArgumentException("permission modification requires a current actor and next counter");
        }
        return permissionMapper.updateAudited(toPermissionEntity(permission), expectedVersionNo) == 1;
    }

    @Override
    public Optional<IamRole> findRoleById(Long tenantId, Long roleId) {
        if (tenantId == null || roleId == null) {
            return Optional.empty();
        }
        return roleMapper.selectList(Wrappers.lambdaQuery(IamRoleEntity.class)
                        .eq(IamRoleEntity::getTenantId, tenantId)
                        .eq(IamRoleEntity::getId, roleId))
                .stream()
                .findFirst()
                .map(MybatisPlusIamAccessRepository::toRole);
    }

    @Override
    public Optional<IamRole> findRoleByCode(Long tenantId, String roleCode) {
        if (tenantId == null || !hasText(roleCode)) {
            return Optional.empty();
        }
        return roleMapper.selectList(Wrappers.lambdaQuery(IamRoleEntity.class)
                        .eq(IamRoleEntity::getTenantId, tenantId)
                        .eq(IamRoleEntity::getRoleCode, roleCode.trim()))
                .stream()
                .findFirst()
                .map(MybatisPlusIamAccessRepository::toRole);
    }

    @Override
    public Optional<IamRole> lockRoleById(Long tenantId, Long roleId) {
        if (tenantId == null || roleId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(roleMapper.selectByTenantAndIdForUpdate(tenantId, roleId))
                .map(MybatisPlusIamAccessRepository::toRole);
    }

    @Override
    public Optional<IamUser> findUserById(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(roleUserQueryMapper.selectUserById(tenantId, userId))
                .map(userConverter::toDomain);
    }

    @Override
    public List<IamRole> findRolesByUserId(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) {
            return List.of();
        }
        return roleUserQueryMapper.selectRolesByUserId(tenantId, userId).stream()
                .map(MybatisPlusIamAccessRepository::toRole)
                .toList();
    }

    @Override
    public IamRoleUserPage findRoleUsers(IamRoleUserQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        String keyword = normalizeKeyword(query.keyword());
        return new IamRoleUserPage(
                roleUserQueryMapper.selectRoleUsers(
                        query.tenantId(),
                        query.roleId(),
                        query.userType().name(),
                        query.assignedOnly(),
                        keyword,
                        query.pageSize(),
                        query.offset()
                ),
                roleUserQueryMapper.countRoleUsers(
                        query.tenantId(),
                        query.roleId(),
                        query.userType().name(),
                        query.assignedOnly(),
                        keyword
                )
        );
    }

    @Override
    public boolean userHasRole(Long tenantId, Long userId, Long roleId) {
        if (tenantId == null || userId == null || roleId == null) {
            return false;
        }
        return userRoleMapper.selectCount(userRolePredicate(tenantId, userId, roleId)) > 0;
    }

    @Override
    public long countActiveUsersByRoleCode(Long tenantId, String roleCode) {
        if (tenantId == null || !hasText(roleCode)) {
            return 0;
        }
        return roleUserQueryMapper.countActiveUsersByRoleCode(tenantId, roleCode);
    }

    @Override
    public long countUserRoles(Long tenantId, Long roleId) {
        if (tenantId == null || roleId == null) {
            return 0;
        }
        return userRoleMapper.selectCount(Wrappers.lambdaQuery(IamUserRoleEntity.class)
                .eq(IamUserRoleEntity::getTenantId, tenantId)
                .eq(IamUserRoleEntity::getRoleId, roleId));
    }

    @Override
    public void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        rolePermissionMapper.delete(Wrappers.lambdaQuery(IamRolePermissionEntity.class)
                .eq(IamRolePermissionEntity::getTenantId, tenantId)
                .eq(IamRolePermissionEntity::getRoleId, roleId));
        changeRoleDataScopes(tenantId, roleId, findRoleDataScopeIds(tenantId, roleId), List.of(), source);
        roleMapper.delete(Wrappers.lambdaQuery(IamRoleEntity.class)
                .eq(IamRoleEntity::getTenantId, tenantId)
                .eq(IamRoleEntity::getId, roleId));
    }

    @Override
    public void deleteUserRolesByTenantId(Long tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        userRoleMapper.delete(Wrappers.lambdaQuery(IamUserRoleEntity.class)
                .eq(IamUserRoleEntity::getTenantId, tenantId));
    }

    @Override
    public Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId) {
        if (tenantId == null || appId == null || permissionId == null) {
            return Optional.empty();
        }
        return permissionMapper.selectList(permissionTenantVisible(tenantId, appId)
                        .eq(IamPermissionEntity::getId, permissionId))
                .stream()
                .findFirst()
                .map(MybatisPlusIamAccessRepository::toPermission);
    }

    @Override
    public Optional<IamPermission> findPermissionForMetadataOwner(MetadataScope ownerScope,
            Long appId, Long tenantId, String permissionCode) {
        Objects.requireNonNull(ownerScope, "ownerScope");
        if (!hasText(permissionCode) || ownerScope == MetadataScope.GLOBAL && (appId != null || tenantId != null)
                || ownerScope == MetadataScope.APP && (appId == null || tenantId != null)
                || ownerScope == MetadataScope.TENANT && (appId == null || tenantId == null)) {
            throw new IllegalArgumentException("IAM_PERMISSION_OWNER_INVALID");
        }
        var query = Wrappers.lambdaQuery(IamPermissionEntity.class).eq(IamPermissionEntity::getPermissionCode, permissionCode);
        query.and(scope -> {
            scope.eq(IamPermissionEntity::getMetadataScope, MetadataScope.GLOBAL.name())
                    .isNull(IamPermissionEntity::getAppId).isNull(IamPermissionEntity::getTenantId);
            if (ownerScope != MetadataScope.GLOBAL) {
                scope.or(app -> app.eq(IamPermissionEntity::getMetadataScope, MetadataScope.APP.name())
                        .eq(IamPermissionEntity::getAppId, appId).isNull(IamPermissionEntity::getTenantId));
            }
            if (ownerScope == MetadataScope.TENANT) {
                scope.or(tenant -> tenant.eq(IamPermissionEntity::getMetadataScope, MetadataScope.TENANT.name())
                        .eq(IamPermissionEntity::getAppId, appId).eq(IamPermissionEntity::getTenantId, tenantId));
            }
        });
        return permissionMapper.selectList(query).stream()
                .sorted(java.util.Comparator.comparingInt(MybatisPlusIamAccessRepository::scopePriority))
                .findFirst().map(MybatisPlusIamAccessRepository::toPermission);
    }

    @Override
    public Optional<IamPermission> findPermissionByCode(Long tenantId, Long appId, String permissionCode) {
        if (tenantId == null || appId == null || !hasText(permissionCode)) {
            return Optional.empty();
        }
        return findPermissionForMetadataOwner(MetadataScope.TENANT, appId, tenantId, permissionCode.trim())
                .filter(permission -> permission.status() == IamPermissionStatus.ACTIVE);
    }

    @Override
    public List<IamRole> findRoles(Long tenantId) {
        if (tenantId == null) {
            return List.of();
        }
        return roleMapper.selectList(Wrappers.lambdaQuery(IamRoleEntity.class)
                        .eq(IamRoleEntity::getTenantId, tenantId)
                        .orderByAsc(IamRoleEntity::getRoleCode))
                .stream()
                .map(MybatisPlusIamAccessRepository::toRole)
                .toList();
    }

    @Override
    public List<IamPermission> findPermissions(Long tenantId, Long appId, IamPermissionType permissionType) {
        if (tenantId == null || appId == null) {
            return List.of();
        }
        LambdaQueryWrapper<IamPermissionEntity> wrapper = permissionTenantVisible(tenantId, appId)
                .orderByAsc(IamPermissionEntity::getPermissionCode);
        if (permissionType != null) {
            wrapper.eq(IamPermissionEntity::getPermissionType, permissionType.name());
        }
        return permissionMapper.selectList(wrapper)
                .stream()
                .map(MybatisPlusIamAccessRepository::toPermission)
                .toList();
    }

    @Override
    public List<Long> findRolePermissionIds(Long tenantId, Long roleId) {
        if (tenantId == null || roleId == null) {
            return List.of();
        }
        return rolePermissionMapper.selectList(Wrappers.lambdaQuery(IamRolePermissionEntity.class)
                        .eq(IamRolePermissionEntity::getTenantId, tenantId)
                        .eq(IamRolePermissionEntity::getRoleId, roleId))
                .stream()
                .map(IamRolePermissionEntity::getPermissionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    @Override
    public Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId) {
        if (tenantId == null || appId == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(permissionMapper.selectApiKeyEnabledCodes(tenantId, appId));
    }

    @Override
    public void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(grants, "grants must not be null");
        rolePermissionMapper.delete(Wrappers.lambdaQuery(IamRolePermissionEntity.class)
                .eq(IamRolePermissionEntity::getTenantId, tenantId)
                .eq(IamRolePermissionEntity::getRoleId, roleId));
        grants.stream()
                .map(MybatisPlusIamAccessRepository::toRolePermissionEntity)
                .forEach(rolePermissionMapper::insert);
    }

    @Override
    public void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(roleId, "roleId");
        Objects.requireNonNull(permissionIds, "permissionIds");
        if (permissionIds.isEmpty()) return;
        rolePermissionMapper.delete(Wrappers.lambdaQuery(IamRolePermissionEntity.class)
                .eq(IamRolePermissionEntity::getTenantId, tenantId)
                .eq(IamRolePermissionEntity::getRoleId, roleId)
                .in(IamRolePermissionEntity::getPermissionId, permissionIds));
    }

    @Override
    public void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(grants, "grants must not be null");
        userRoleMapper.delete(Wrappers.lambdaQuery(IamUserRoleEntity.class)
                .eq(IamUserRoleEntity::getTenantId, tenantId)
                .eq(IamUserRoleEntity::getUserId, userId));
        grants.stream()
                .map(MybatisPlusIamAccessRepository::toUserRoleEntity)
                .forEach(userRoleMapper::insert);
    }

    @Override
    public List<IamUserRoleGrant> addUserRoles(List<IamUserRoleGrant> grants) {
        Objects.requireNonNull(grants, "grants must not be null");
        List<IamUserRoleGrant> inserted = new ArrayList<>();
        for (IamUserRoleGrant grant : grants) {
            Objects.requireNonNull(grant, "grant must not be null");
            int changed = userRoleMapper.insertIgnoringConflict(
                    grant.grantId(),
                    grant.tenantId(),
                    grant.userId(),
                    grant.roleId(),
                    grant.createdAt()
            );
            if (changed > 0) {
                inserted.add(grant);
            }
        }
        return List.copyOf(inserted);
    }

    @Override
    public void removeUserRole(Long tenantId, Long userId, Long roleId) {
        if (tenantId == null || userId == null || roleId == null) {
            return;
        }
        userRoleMapper.delete(userRolePredicate(tenantId, userId, roleId));
    }

    @Override
    public List<IamDataScope> findDataScopes(Long tenantId) {
        if (tenantId == null) {
            return List.of();
        }
        return dataScopeMapper.selectList(Wrappers.lambdaQuery(IamDataScopeEntity.class)
                        .eq(IamDataScopeEntity::getTenantId, tenantId)
                        .orderByAsc(IamDataScopeEntity::getResourceCode)
                        .orderByAsc(IamDataScopeEntity::getId))
                .stream()
                .map(MybatisPlusIamAccessRepository::toDataScope)
                .toList();
    }

    @Override
    public void saveDataScope(IamDataScope dataScope) {
        Objects.requireNonNull(dataScope, "dataScope must not be null");
        MybatisPlusRepositorySupport.upsertById(dataScopeMapper, toDataScopeEntity(dataScope));
    }

    @Override
    public Optional<IamDataScope> findDataScope(
            Long tenantId,
            String resourceCode,
            DataScopeType scopeType,
            String bindingType,
            String bindingId
    ) {
        if (tenantId == null || !hasText(resourceCode) || scopeType == null) {
            return Optional.empty();
        }
        LambdaQueryWrapper<IamDataScopeEntity> wrapper = Wrappers.lambdaQuery(IamDataScopeEntity.class)
                        .eq(IamDataScopeEntity::getTenantId, tenantId)
                        .eq(IamDataScopeEntity::getResourceCode, resourceCode.trim())
                        .eq(IamDataScopeEntity::getScopeType, scopeType.name());
        String normalizedBindingType = normalizeNullable(bindingType);
        String normalizedBindingId = normalizeNullable(bindingId);
        if (normalizedBindingType == null) {
            wrapper.isNull(IamDataScopeEntity::getBindingType);
        } else {
            wrapper.eq(IamDataScopeEntity::getBindingType, normalizedBindingType);
        }
        if (normalizedBindingId == null) {
            wrapper.isNull(IamDataScopeEntity::getBindingId);
        } else {
            wrapper.eq(IamDataScopeEntity::getBindingId, normalizedBindingId);
        }
        return dataScopeMapper.selectList(wrapper.orderByAsc(IamDataScopeEntity::getId))
                .stream()
                .findFirst()
                .map(MybatisPlusIamAccessRepository::toDataScope);
    }

    @Override
    public List<Long> findRoleDataScopeIds(Long tenantId, Long roleId) {
        if (tenantId == null || roleId == null) {
            return List.of();
        }
        return roleDataScopeMapper.selectList(Wrappers.lambdaQuery(IamRoleDataScopeEntity.class)
                        .eq(IamRoleDataScopeEntity::getTenantId, tenantId)
                        .eq(IamRoleDataScopeEntity::getRoleId, roleId))
                .stream()
                .map(IamRoleDataScopeEntity::getDataScopeId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    @Override
    public void changeRoleDataScopes(Long tenantId, Long roleId, List<Long> removedScopeIds,
            List<IamRoleDataScopeGrant> grants, IamScopeChangeSource source) {
        if (!source.tenantId().equals(tenantId)) {
            throw new IllegalArgumentException("scope action tenant must match tenantId");
        }
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(roleId, "roleId must not be null");
        Objects.requireNonNull(grants, "grants must not be null");
        for (IamRoleDataScopeGrant grant : grants) {
            Objects.requireNonNull(grant, "grant must not be null");
            if (!tenantId.equals(grant.tenantId())) {
                throw new IllegalArgumentException("grant tenantId must match tenantId");
            }
            if (!roleId.equals(grant.roleId())) {
                throw new IllegalArgumentException("grant roleId must match roleId");
            }
        }
        if (!removedScopeIds.isEmpty()) {
            var predicate = Wrappers.lambdaQuery(IamRoleDataScopeEntity.class)
                    .eq(IamRoleDataScopeEntity::getTenantId, tenantId)
                    .eq(IamRoleDataScopeEntity::getRoleId, roleId)
                    .in(IamRoleDataScopeEntity::getDataScopeId, removedScopeIds);
            List<IamRoleDataScopeEntity> removed = roleDataScopeMapper.selectList(predicate);
            if (removed.size() != removedScopeIds.size() || roleDataScopeMapper.delete(predicate) != removed.size()) {
                throw new IllegalStateException("role data scopes changed during revocation");
            }
            removed.forEach(row -> appendScopeAction(row, IamScopeChangeSource.Action.REVOKED, source));
        }
        for (IamRoleDataScopeGrant grant : grants) {
            var row = toRoleDataScopeEntity(grant);
            if (roleDataScopeMapper.insert(row) != 1) {
                throw new IllegalStateException("role data scope grant was not persisted");
            }
            appendScopeAction(row, IamScopeChangeSource.Action.GRANTED, source);
        }
    }

    private void appendScopeAction(IamRoleDataScopeEntity row, IamScopeChangeSource.Action action,
            IamScopeChangeSource source) {
        if (roleDataScopeMapper.appendAction(MybatisPlusIdGenerator.nextId(), row, action, source) != 1) {
            throw new IllegalStateException("role data scope action was not persisted");
        }
    }

    @Override
    public List<IamRolePermissionGrant> addRolePermissions(List<IamRolePermissionGrant> grants) {
        Objects.requireNonNull(grants, "grants must not be null");
        List<IamRolePermissionGrant> inserted = new ArrayList<>();
        for (IamRolePermissionGrant grant : grants) {
            Objects.requireNonNull(grant, "grant must not be null");
            int changed = rolePermissionMapper.insertIgnoringConflict(
                    grant.grantId(),
                    grant.tenantId(),
                    grant.roleId(),
                    grant.permissionId(),
                    grant.createdAt()
            );
            if (changed > 0) {
                inserted.add(grant);
            }
        }
        return List.copyOf(inserted);
    }

    private static LambdaQueryWrapper<IamUserRoleEntity> eqUserId(Long tenantId, Long userId) {
        return Wrappers.lambdaQuery(IamUserRoleEntity.class)
                .eq(IamUserRoleEntity::getTenantId, tenantId)
                .eq(IamUserRoleEntity::getUserId, userId);
    }

    private static LambdaQueryWrapper<IamUserRoleEntity> userRolePredicate(
            Long tenantId,
            Long userId,
            Long roleId
    ) {
        return eqUserId(tenantId, userId).eq(IamUserRoleEntity::getRoleId, roleId);
    }

    private static LambdaQueryWrapper<IamOrgMemberEntity> eqOrgMemberUserId(Long tenantId, Long userId) {
        return Wrappers.lambdaQuery(IamOrgMemberEntity.class)
                .eq(IamOrgMemberEntity::getTenantId, tenantId)
                .eq(IamOrgMemberEntity::getUserId, userId)
                .eq(IamOrgMemberEntity::getStatus, "ACTIVE");
    }

    private static LambdaQueryWrapper<IamPermissionEntity> permissionTenantVisible(Long tenantId, Long appId) {
        return Wrappers.lambdaQuery(IamPermissionEntity.class)
                .and(wrapper -> wrapper
                        .eq(IamPermissionEntity::getMetadataScope, MetadataScope.GLOBAL.name())
                        .or(appScope -> appScope
                                .eq(IamPermissionEntity::getMetadataScope, MetadataScope.APP.name())
                                .isNull(IamPermissionEntity::getTenantId)
                                .eq(IamPermissionEntity::getAppId, appId))
                        .or(tenantScope -> tenantScope
                                .eq(IamPermissionEntity::getMetadataScope, MetadataScope.TENANT.name())
                                .eq(IamPermissionEntity::getTenantId, tenantId)
                                .eq(IamPermissionEntity::getAppId, appId)));
    }

    private static IamRoleEntity toRoleEntity(IamRole role) {
        Objects.requireNonNull(role, "role must not be null");
        IamRoleEntity entity = new IamRoleEntity();
        entity.setId(role.roleId());
        entity.setTenantId(role.tenantId());
        entity.setRoleCode(role.roleCode());
        entity.setRoleName(role.roleName());
        entity.setUserType(role.userType().name());
        entity.setStatus(role.status().name());
        entity.setDescription(role.description());
        entity.setCreatedAt(role.createdAt());
        entity.setUpdatedAt(role.updatedAt());
        return entity;
    }

    private static IamDataScope toDataScope(IamDataScopeEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamDataScope(
                entity.getId(),
                entity.getTenantId(),
                entity.getResourceCode(),
                DataScopeType.valueOf(entity.getScopeType()),
                entity.getBindingType(),
                entity.getBindingId(),
                entity.getDescription()
        );
    }

    private static IamRole toRole(IamRoleEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new IamRole(
                entity.getTenantId(),
                entity.getId(),
                entity.getRoleCode(),
                entity.getRoleName(),
                IamUserType.valueOf(entity.getUserType()),
                IamRoleStatus.valueOf(entity.getStatus()),
                entity.getDescription(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    private static IamPermissionEntity toPermissionEntity(IamPermission permission) {
        Objects.requireNonNull(permission, "permission must not be null");
        IamPermissionEntity entity = new IamPermissionEntity();
        entity.setId(permission.permissionId());
        entity.setTenantId(permission.tenantId());
        entity.setAppId(permission.appId());
        entity.setMetadataScope(permission.metadataScope().name());
        entity.setPermissionCode(permission.permissionCode());
        entity.setPermissionName(permission.permissionName());
        entity.setPermissionType(permission.permissionType().name());
        entity.setResourceCode(permission.resourceCode());
        entity.setActionCode(permission.actionCode());
        entity.setStatus(permission.status().name());
        entity.setApiKeyEnabled(permission.apiKeyEnabled());
        entity.setApiKeyRiskLevel(permission.apiKeyRiskLevel().name());
        entity.setDescription(permission.description());
        entity.setCreatedAt(permission.createdAt());
        entity.setUpdatedAt(permission.updatedAt());
        entity.setCreatedByType(permission.createdBy().type().name());
        entity.setCreatedById(permission.createdBy().id());
        entity.setCreatedExecutionReference(permission.createdBy().executionReference());
        entity.setUpdatedByType(permission.updatedBy().type().name());
        entity.setUpdatedById(permission.updatedBy().id());
        entity.setUpdatedExecutionReference(permission.updatedBy().executionReference());
        entity.setVersionNo(permission.versionNo());
        return entity;
    }

    private static IamPermission toPermission(IamPermissionEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        MetadataScope metadataScope = metadataScope(entity);
        return new IamPermission(
                entity.getTenantId(),
                entity.getAppId(),
                metadataScope,
                entity.getId(),
                entity.getPermissionCode(),
                entity.getPermissionName(),
                IamPermissionType.valueOf(entity.getPermissionType()),
                entity.getResourceCode(),
                entity.getActionCode(),
                IamPermissionStatus.valueOf(entity.getStatus()),
                Boolean.TRUE.equals(entity.getApiKeyEnabled()),
                apiKeyRiskLevel(entity.getApiKeyRiskLevel()),
                entity.getDescription(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getCreatedByType()), entity.getCreatedById(),
                        entity.getCreatedExecutionReference()),
                new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getUpdatedByType()), entity.getUpdatedById(),
                        entity.getUpdatedExecutionReference()),
                entity.getVersionNo()
        );
    }

    private static IamDataScopeEntity toDataScopeEntity(IamDataScope dataScope) {
        Objects.requireNonNull(dataScope, "dataScope must not be null");
        IamDataScopeEntity entity = new IamDataScopeEntity();
        entity.setId(dataScope.dataScopeId());
        entity.setTenantId(dataScope.tenantId());
        entity.setResourceCode(dataScope.resourceCode());
        entity.setScopeType(dataScope.scopeType().name());
        entity.setBindingType(dataScope.bindingType());
        entity.setBindingId(dataScope.bindingId());
        entity.setDescription(dataScope.description());
        entity.setCreatedAt(java.time.Instant.now());
        entity.setUpdatedAt(java.time.Instant.now());
        return entity;
    }

    private static IamRolePermissionEntity toRolePermissionEntity(IamRolePermissionGrant grant) {
        Objects.requireNonNull(grant, "grant must not be null");
        IamRolePermissionEntity entity = new IamRolePermissionEntity();
        entity.setId(grant.grantId());
        entity.setTenantId(grant.tenantId());
        entity.setRoleId(grant.roleId());
        entity.setPermissionId(grant.permissionId());
        entity.setCreatedAt(grant.createdAt());
        return entity;
    }

    private static IamUserRoleEntity toUserRoleEntity(IamUserRoleGrant grant) {
        Objects.requireNonNull(grant, "grant must not be null");
        IamUserRoleEntity entity = new IamUserRoleEntity();
        entity.setId(grant.grantId());
        entity.setTenantId(grant.tenantId());
        entity.setUserId(grant.userId());
        entity.setRoleId(grant.roleId());
        entity.setCreatedAt(grant.createdAt());
        return entity;
    }

    private static IamRoleDataScopeEntity toRoleDataScopeEntity(IamRoleDataScopeGrant grant) {
        Objects.requireNonNull(grant, "grant must not be null");
        IamRoleDataScopeEntity entity = new IamRoleDataScopeEntity();
        entity.setId(grant.grantId());
        entity.setTenantId(grant.tenantId());
        entity.setRoleId(grant.roleId());
        entity.setDataScopeId(grant.dataScopeId());
        entity.setCreatedAt(grant.createdAt());
        return entity;
    }

    private static boolean isActive(String status) {
        return status == null || "ACTIVE".equals(status);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalizeKeyword(String keyword) {
        if (!hasText(keyword)) {
            return null;
        }
        return keyword.trim();
    }

    private static IamApiKeyPermissionRiskLevel apiKeyRiskLevel(String value) {
        if (!hasText(value)) {
            return IamApiKeyPermissionRiskLevel.FORBIDDEN;
        }
        return IamApiKeyPermissionRiskLevel.valueOf(value);
    }

    private static MetadataScope metadataScope(IamPermissionEntity entity) {
        if (!hasText(entity.getMetadataScope())) {
            throw new IllegalStateException("permission requires its explicit metadata scope");
        }
        return MetadataScope.valueOf(entity.getMetadataScope());
    }

    private static int scopePriority(IamPermissionEntity permission) {
        return switch (metadataScope(permission)) {
            case TENANT -> 1;
            case APP -> 2;
            case GLOBAL -> 3;
        };
    }

    private static String normalizeNullable(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Long primaryOrgId(List<IamOrgMemberEntity> orgMembers) {
        return orgMembers.stream()
                .filter(IamOrgMemberEntity::isPrimaryMember)
                .findFirst()
                .or(() -> orgMembers.stream().findFirst())
                .map(IamOrgMemberEntity::getOrgId)
                .orElse(null);
    }

    private static <T> List<T> selectBatch(Function<Collection<Long>, List<T>> selector, List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return selector.apply(ids);
    }
}
