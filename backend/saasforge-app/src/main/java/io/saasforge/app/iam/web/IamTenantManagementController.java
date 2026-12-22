package io.saasforge.app.iam.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.iam.application.BindManagedTenantUsersCommand;
import io.saasforge.iam.application.CreateManagedTenantCommand;
import io.saasforge.iam.application.DeleteManagedTenantCommand;
import io.saasforge.iam.application.IamManagedTenantUserCandidatePage;
import io.saasforge.iam.application.IamManagedTenantUserCandidateView;
import io.saasforge.iam.application.IamManagedTenantUserView;
import io.saasforge.iam.application.IamManagedTenantView;
import io.saasforge.iam.application.IamTenantManagementService;
import io.saasforge.iam.application.UnbindManagedTenantUserCommand;
import io.saasforge.iam.application.UpdateManagedTenantCommand;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamTenantCandidate;
import io.saasforge.iam.port.IamTenantCandidatePage;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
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

@RestController
@RequestMapping("/api/v1/iam")
@RequirePrincipal(PrincipalType.SYS_USER)
public class IamTenantManagementController {

    private final IamTenantManagementService tenantManagementService;

    public IamTenantManagementController(IamTenantManagementService tenantManagementService) {
        this.tenantManagementService = tenantManagementService;
    }

    @GetMapping("/tenants")
    @RequirePermission(permissionCode = "iam:tenant:read", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<List<IamManagedTenantView>> listTenants() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(tenantManagementService.listTenants(context));
    }

    @GetMapping("/apps")
    @RequirePermission(permissionCode = "iam:tenant:read", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<List<IamApp>> listApps() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(tenantManagementService.listApps(context));
    }

    @GetMapping("/tenants/candidates")
    @RequirePermission(permissionCode = "iam:tenant:read", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamTenantCandidate>> searchTenantCandidates(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) List<Long> ids,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamTenantCandidatePage page = tenantManagementService.searchTenantCandidates(
                context, keyword, ids, pageRequest.pageNo(), pageRequest.pageSize());
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @PostMapping("/tenants")
    @RequirePermission(permissionCode = "iam:tenant:create", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<IamManagedTenantView> createTenant(@RequestBody CreateManagedTenantRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(tenantManagementService.createTenant(context, new CreateManagedTenantCommand(
                context.actor().actorId(),
                request.tenantCode(),
                request.tenantName(),
                request.tenantType(),
                request.status(),
                request.appIds()
        )));
    }

    @PutMapping("/tenants/{tenantId}")
    @RequirePermission(permissionCode = "iam:tenant:update", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<IamManagedTenantView> updateTenant(
            @PathVariable Long tenantId,
            @RequestBody UpdateManagedTenantRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(tenantManagementService.updateTenant(context, new UpdateManagedTenantCommand(
                tenantId,
                request.tenantName(),
                request.tenantType(),
                request.status(),
                request.appIds()
        )));
    }

    @DeleteMapping("/tenants/{tenantId}")
    @RequirePermission(permissionCode = "iam:tenant:delete", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<Void> deleteTenant(@PathVariable Long tenantId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        tenantManagementService.deleteTenant(context, new DeleteManagedTenantCommand(tenantId));
        return WebResponse.success(null);
    }

    @GetMapping("/tenants/{tenantId}/users")
    @RequirePermission(permissionCode = "iam:tenant:read", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<List<IamManagedTenantUserView>> listTenantUsers(@PathVariable Long tenantId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(tenantManagementService.listTenantUsers(context, tenantId));
    }

    @GetMapping("/tenants/{tenantId}/user-candidates")
    @RequirePermission(permissionCode = "iam:tenant:read", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamManagedTenantUserCandidateView>> searchTenantUserCandidates(
            @PathVariable Long tenantId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamManagedTenantUserCandidatePage page = tenantManagementService.searchTenantUserCandidates(
                context,
                tenantId,
                keyword,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @PostMapping("/tenants/{tenantId}/users")
    @RequirePermission(permissionCode = "iam:tenant:bind-user", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<Void> bindTenantUsers(
            @PathVariable Long tenantId,
            @RequestBody BindManagedTenantUsersRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        tenantManagementService.bindTenantUsers(
                context,
                new BindManagedTenantUsersCommand(tenantId, request.userIds(), request.shouldGrantSuperAdmin())
        );
        return WebResponse.success(null);
    }

    @DeleteMapping("/tenants/{tenantId}/users/{userId}")
    @RequirePermission(permissionCode = "iam:tenant:bind-user", resourceCode = "iam:tenant", scope = DataScopeType.ALL)
    public WebResponse<Void> unbindTenantUser(@PathVariable Long tenantId, @PathVariable Long userId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        tenantManagementService.unbindTenantUser(context, new UnbindManagedTenantUserCommand(tenantId, userId));
        return WebResponse.success(null);
    }
}
