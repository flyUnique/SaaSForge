package io.saasforge.iam.port;


import io.saasforge.iam.application.IamRoleUserPage;
import io.saasforge.iam.application.IamRoleUserQuery;
import io.saasforge.iam.core.access.IamAccessProfile;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamScopeChangeSource;
import io.saasforge.iam.core.access.IamRoleDataScopeGrant;
import io.saasforge.iam.core.access.IamRolePermissionGrant;
import io.saasforge.iam.core.access.IamUserRoleGrant;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.security.DataScopeType;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface IamAccessRepository {

    IamAccessProfile findAccessProfile(Long tenantId, Long userId, Long appId);

    /** Reuses the user fact just read by the caller; role and grant facts are always read afresh. */
    IamAccessProfile findAccessProfile(Long tenantId, IamUser user, Long appId);

    void saveRole(IamRole role);

    void insertPermission(IamPermission permission);

    boolean updatePermission(IamPermission permission, long expectedVersionNo);

    Optional<IamRole> findRoleById(Long tenantId, Long roleId);

    Optional<IamRole> findRoleByCode(Long tenantId, String roleCode);

    Optional<IamRole> lockRoleById(Long tenantId, Long roleId);

    Optional<IamUser> findUserById(Long tenantId, Long userId);

    List<IamRole> findRolesByUserId(Long tenantId, Long userId);

    IamRoleUserPage findRoleUsers(IamRoleUserQuery query);

    boolean userHasRole(Long tenantId, Long userId, Long roleId);

    long countActiveUsersByRoleCode(Long tenantId, String roleCode);

    long countUserRoles(Long tenantId, Long roleId);

    void deleteRole(Long tenantId, Long roleId, IamScopeChangeSource source);

    void deleteUserRolesByTenantId(Long tenantId);

    Optional<IamPermission> findPermissionById(Long tenantId, Long appId, Long permissionId);

    Optional<IamPermission> findPermissionForMetadataOwner(
            io.saasforge.metadata.MetadataScope ownerScope,
            Long appId, Long tenantId, String permissionCode);

    Optional<IamPermission> findPermissionByCode(Long tenantId, Long appId, String permissionCode);

    List<IamRole> findRoles(Long tenantId);

    List<IamPermission> findPermissions(Long tenantId, Long appId, IamPermissionType permissionType);

    List<Long> findRolePermissionIds(Long tenantId, Long roleId);

    Set<String> findApiKeyEnabledPermissionCodes(Long tenantId, Long appId);

    void replaceRolePermissions(Long tenantId, Long roleId, List<IamRolePermissionGrant> grants);

    void removeRolePermissions(Long tenantId, Long roleId, List<Long> permissionIds);

    void replaceUserRoles(Long tenantId, Long userId, List<IamUserRoleGrant> grants);

    List<IamUserRoleGrant> addUserRoles(List<IamUserRoleGrant> grants);

    void removeUserRole(Long tenantId, Long userId, Long roleId);

    List<IamDataScope> findDataScopes(Long tenantId);

    void saveDataScope(IamDataScope dataScope);

    Optional<IamDataScope> findDataScope(
            Long tenantId,
            String resourceCode,
            DataScopeType scopeType,
            String bindingType,
            String bindingId
    );

    List<Long> findRoleDataScopeIds(Long tenantId, Long roleId);

    void changeRoleDataScopes(Long tenantId, Long roleId, List<Long> removedScopeIds,
            List<IamRoleDataScopeGrant> grants, IamScopeChangeSource source);

    List<IamRolePermissionGrant> addRolePermissions(List<IamRolePermissionGrant> grants);

}
