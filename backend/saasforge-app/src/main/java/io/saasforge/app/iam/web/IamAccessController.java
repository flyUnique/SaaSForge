package io.saasforge.app.iam.web;


import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.iam.application.AddRoleUsersCommand;
import io.saasforge.iam.application.CreatePermissionCommand;
import io.saasforge.iam.application.CreateRoleCommand;
import io.saasforge.iam.application.DeleteRoleCommand;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.application.IamRoleDetailQueryService;
import io.saasforge.iam.application.IamRoleEmployeeQuery;
import io.saasforge.iam.application.IamRoleUserPage;
import io.saasforge.iam.application.IamRoleUserView;
import io.saasforge.iam.application.IamRoleMenuPermissionService;
import io.saasforge.iam.application.IamRoleMenuPermissionView;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.application.ReplaceRoleDataScopesCommand;
import io.saasforge.iam.application.ReplaceUserRolesCommand;
import io.saasforge.iam.application.RemoveRoleUserCommand;
import io.saasforge.iam.application.UpdatePermissionCommand;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/iam")
@RequirePrincipal(PrincipalType.SYS_USER)
public class IamAccessController {

    private final IamAccessManagementService managementService;
    private final IamRoleDetailQueryService roleDetailQueryService;
    private final IamRoleMenuPermissionService menuPermissions;

    public IamAccessController(
            IamAccessManagementService managementService,
            IamRoleDetailQueryService roleDetailQueryService,
            IamRoleMenuPermissionService menuPermissions
    ) {
        this.managementService = managementService;
        this.roleDetailQueryService = roleDetailQueryService;
        this.menuPermissions = menuPermissions;
    }

    @PostMapping("/roles")
    @RequirePermission(permissionCode = "iam:role:create", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<IamRole> createRole(@RequestBody CreateRoleRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamRole role = managementService.createRole(new CreateRoleCommand(
                context.tenantId(),
                request.roleCode(),
                request.roleName(),
                request.userType(),
                request.description()
        ));
        return WebResponse.success(role);
    }

    @DeleteMapping("/roles/{roleId}")
    @RequirePermission(permissionCode = "iam:role:delete", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<Void> deleteRole(@PathVariable Long roleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.deleteRole(context, new DeleteRoleCommand(context.tenantId(), roleId));
        return WebResponse.success(null);
    }

    @GetMapping("/roles")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<IamRole>> listRoles() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(managementService.listRoles(context.tenantId()));
    }

    @GetMapping("/roles/{roleId}/employees")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamEmployeeOrganizationView>> listRoleEmployees(
            @PathVariable Long roleId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamEmployeeOrganizationPage page = roleDetailQueryService.listEmployees(new IamRoleEmployeeQuery(
                context.tenantId(),
                roleId,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/roles/{roleId}/permissions")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<Long>> listRolePermissionIds(@PathVariable Long roleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(roleDetailQueryService.listPermissionIds(context.tenantId(), roleId));
    }

    @GetMapping("/roles/{roleId}/menu-permissions")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<IamRoleMenuPermissionView> listRoleMenuPermissions(
            @PathVariable Long roleId, @RequestParam IamPermissionArea area) {
        return WebResponse.success(menuPermissions.read(SecurityContextHolder.requireContext(), roleId, area));
    }

    @GetMapping("/data-scopes")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<IamDataScope>> listDataScopes() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(roleDetailQueryService.listDataScopes(context.tenantId()));
    }

    @GetMapping("/roles/{roleId}/data-scopes")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<Long>> listRoleDataScopeIds(@PathVariable Long roleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(roleDetailQueryService.listRoleDataScopeIds(context.tenantId(), roleId));
    }

    @PutMapping("/roles/{roleId}/data-scopes")
    @RequirePermission(permissionCode = "iam:role:grant-permission", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<Void> replaceRoleDataScopes(
            @PathVariable Long roleId,
            @RequestBody ReplaceRoleDataScopesRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.replaceRoleDataScopes(context, new ReplaceRoleDataScopesCommand(
                context.tenantId(), roleId, request.dataScopeIds(), request.expectedDataScopeIds()
        ));
        return WebResponse.success(null);
    }

    @GetMapping("/roles/{roleId}/users")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamRoleUserView>> listRoleUsers(
            @PathVariable Long roleId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamRoleUserPage page = roleDetailQueryService.listRoleUsers(
                context.tenantId(), roleId, keyword, pageRequest.pageNo(), pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/roles/{roleId}/assignable-users")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamRoleUserView>> listAssignableRoleUsers(
            @PathVariable Long roleId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamRoleUserPage page = roleDetailQueryService.listAssignableRoleUsers(
                context.tenantId(), roleId, keyword, pageRequest.pageNo(), pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @PostMapping("/roles/{roleId}/users")
    @RequirePermission(permissionCode = "iam:user:grant-role", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> addRoleUsers(
            @PathVariable Long roleId,
            @RequestBody AddRoleUsersRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.addRoleUsers(new AddRoleUsersCommand(context.tenantId(), roleId, request.userIds()));
        return WebResponse.success(null);
    }

    @DeleteMapping("/roles/{roleId}/users/{userId}")
    @RequirePermission(permissionCode = "iam:user:grant-role", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> removeRoleUser(@PathVariable Long roleId, @PathVariable Long userId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.removeRoleUser(new RemoveRoleUserCommand(context.tenantId(), roleId, userId));
        return WebResponse.success(null);
    }

    @PostMapping("/permissions")
    @RequirePermission(permissionCode = "iam:permission:create", resourceCode = "iam:permission", scope = DataScopeType.ALL)
    public WebResponse<IamPermission> createPermission(@RequestBody CreatePermissionRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamPermission permission = managementService.createPermission(context, new CreatePermissionCommand(context.tenantId(), context.appId(), io.saasforge.metadata.MetadataScope.TENANT, request.permissionCode(), request.permissionName(), request.permissionType(), request.resourceCode(), request.actionCode(), Boolean.TRUE.equals(request.apiKeyEnabled()), request.apiKeyRiskLevel(), request.description()));
        return WebResponse.success(permission);
    }

    @PutMapping("/permissions/{permissionId}")
    @RequirePermission(permissionCode = "iam:permission:update", resourceCode = "iam:permission", scope = DataScopeType.ALL)
    public WebResponse<IamPermission> updatePermission(
            @PathVariable Long permissionId,
            @RequestBody UpdatePermissionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamPermission permission = managementService.updatePermission(context, new UpdatePermissionCommand(
                context.tenantId(),
                context.appId(),
                permissionId,
                request.permissionCode(),
                request.permissionName(),
                request.permissionType(),
                request.resourceCode(),
                request.actionCode(),
                request.apiKeyEnabled(),
                request.apiKeyRiskLevel(),
                request.description()
        ));
        return WebResponse.success(permission);
    }

    @GetMapping("/permissions")
    @RequirePermission(permissionCode = "iam:permission:read", resourceCode = "iam:permission", scope = DataScopeType.ALL)
    public WebResponse<List<IamPermission>> listPermissions(@RequestParam(required = false) IamPermissionType permissionType) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(managementService.listPermissions(
                context.tenantId(), context.appId(), permissionType
        ));
    }

    @PostMapping("/roles/{roleId}/permissions")
    @RequirePermission(permissionCode = "iam:role:grant-permission", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<Void> replaceRolePermissions(
            @PathVariable Long roleId,
            @RequestBody ReplaceRolePermissionsRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        menuPermissions.replace(context, roleId, request.area(), request.permissionIds(), request.expectedRevision());
        return WebResponse.success(null);
    }

    @PostMapping("/users/{userId}/roles")
    @RequirePermission(permissionCode = "iam:user:grant-role", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> replaceUserRoles(
            @PathVariable Long userId,
            @RequestBody ReplaceUserRolesRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.replaceUserRoles(new ReplaceUserRolesCommand(
                context.tenantId(),
                userId,
                request.roleIds()
        ));
        return WebResponse.success(null);
    }

    public record CreateRoleRequest(
            String roleCode,
            String roleName,
            IamUserType userType,
            String description
    ) {
    }

    public record CreatePermissionRequest(
            String permissionCode,
            String permissionName,
            IamPermissionType permissionType,
            String resourceCode,
            String actionCode,
            Boolean apiKeyEnabled,
            IamApiKeyPermissionRiskLevel apiKeyRiskLevel,
            String description
    ) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown permission request field: " + name);
        }
    }

    public record UpdatePermissionRequest(
            String permissionCode,
            String permissionName,
            IamPermissionType permissionType,
            String resourceCode,
            String actionCode,
            Boolean apiKeyEnabled,
            IamApiKeyPermissionRiskLevel apiKeyRiskLevel,
            String description
    ) {
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown permission request field: " + name);
        }
    }

    public record ReplaceRolePermissionsRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            IamPermissionArea area,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<Long> permissionIds,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "读取该角色当前菜单区域时返回的 revision。")
            String expectedRevision
    ) {
        public ReplaceRolePermissionsRequest {
            Objects.requireNonNull(area, "area must not be null");
            if (expectedRevision == null || expectedRevision.isBlank()) {
                throw new IllegalArgumentException("expectedRevision is required");
            }
            permissionIds = List.copyOf(Objects.requireNonNull(permissionIds, "permissionIds must not be null"));
        }
        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown menu authorization field: " + name);
        }
    }

    public record ReplaceRoleDataScopesRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            List<Long> dataScopeIds,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "编辑前该角色的完整数据范围 ID 集合。原授权为空时传空数组。")
            List<Long> expectedDataScopeIds
    ) {
        public ReplaceRoleDataScopesRequest {
            dataScopeIds = List.copyOf(Objects.requireNonNull(dataScopeIds, "dataScopeIds must not be null"));
            expectedDataScopeIds = List.copyOf(Objects.requireNonNull(
                    expectedDataScopeIds, "expectedDataScopeIds must not be null"));
        }

        @com.fasterxml.jackson.annotation.JsonAnySetter
        public void rejectUnknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown role scope field: " + name);
        }
    }

    public record ReplaceUserRolesRequest(
            List<Long> roleIds
    ) {
        public ReplaceUserRolesRequest {
            roleIds = List.copyOf(Objects.requireNonNull(roleIds, "roleIds must not be null"));
        }
    }

    public record AddRoleUsersRequest(
            List<Long> userIds
    ) {
        public AddRoleUsersRequest {
            userIds = List.copyOf(Objects.requireNonNull(userIds, "userIds must not be null"));
        }
    }
}
