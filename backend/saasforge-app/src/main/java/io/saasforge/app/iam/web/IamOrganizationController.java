package io.saasforge.app.iam.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.iam.application.AssignOrgMemberCommand;
import io.saasforge.iam.application.CreateOrgUnitCommand;
import io.saasforge.iam.application.CreatePositionCommand;
import io.saasforge.iam.application.DeleteOrgUnitCommand;
import io.saasforge.iam.application.CreateIamEmployeeCommand;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.application.IamEmployeeManagementService;
import io.saasforge.iam.application.IamEmployeeDetailView;
import io.saasforge.iam.application.IamOrganizationManagementService;
import io.saasforge.iam.application.IamOrganizationUnitView;
import io.saasforge.iam.application.IamRoleDetailQueryService;
import io.saasforge.iam.application.RemoveOrgMemberCommand;
import io.saasforge.iam.application.SetPrimaryOrgMemberCommand;
import io.saasforge.iam.application.SwitchOrgMemberCommand;
import io.saasforge.iam.application.UpdateIamEmployeeCommand;
import io.saasforge.iam.application.UpdateOrgUnitCommand;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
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
public class IamOrganizationController {

    private final IamOrganizationManagementService managementService;
    private final IamEmployeeManagementService employeeManagementService;
    private final IamRoleDetailQueryService roleDetailQueryService;

    public IamOrganizationController(
            IamOrganizationManagementService managementService,
            IamEmployeeManagementService employeeManagementService,
            IamRoleDetailQueryService roleDetailQueryService
    ) {
        this.managementService = managementService;
        this.employeeManagementService = employeeManagementService;
        this.roleDetailQueryService = roleDetailQueryService;
    }

    @PostMapping("/org-units")
    @RequirePermission(permissionCode = "iam:org:create", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<IamOrgUnit> createOrgUnit(@RequestBody CreateOrgUnitRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamOrgUnit orgUnit = managementService.createOrgUnit(new CreateOrgUnitCommand(
                context.tenantId(),
                request.parentId(),
                request.orgName(),
                request.orgType(),
                request.leaderUserId()
        ));
        return WebResponse.success(orgUnit);
    }

    @GetMapping("/org-units")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<IamOrganizationUnitView>> listOrgUnits() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(managementService.listOrgUnitViews(context.tenantId()));
    }

    @PutMapping("/org-units/{orgId}")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<IamOrgUnit> updateOrgUnit(
            @PathVariable Long orgId,
            @RequestBody UpdateOrgUnitRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamOrgUnit orgUnit = managementService.updateOrgUnit(new UpdateOrgUnitCommand(
                context.tenantId(),
                orgId,
                request.orgName(),
                request.orgType(),
                request.leaderUserId()
        ));
        return WebResponse.success(orgUnit);
    }

    @PostMapping("/positions")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<IamPosition> createPosition(@RequestBody CreatePositionRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamPosition position = managementService.createPosition(new CreatePositionCommand(
                context.tenantId(),
                request.orgId(),
                request.positionCode(),
                request.positionName(),
                request.description()
        ));
        return WebResponse.success(position);
    }

    @PostMapping("/org-members")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<IamOrgMember> assignOrgMember(@RequestBody AssignOrgMemberRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamOrgMember member = managementService.assignOrgMember(new AssignOrgMemberCommand(
                context.tenantId(),
                request.orgId(),
                request.userId(),
                request.positionId(),
                request.primaryMember(),
                request.leader()
        ));
        return WebResponse.success(member);
    }

    @GetMapping("/org-units/{orgId}/members")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<IamOrgMember>> listOrgMembers(@PathVariable Long orgId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(managementService.listOrgMembers(context.tenantId(), orgId));
    }

    @GetMapping("/employees")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<PageResult<IamEmployeeOrganizationView>> listEmployees(
            @RequestParam(required = false) Long orgId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        IamEmployeeOrganizationPage page = managementService.listEmployees(new IamEmployeeOrganizationQuery(
                context.tenantId(),
                orgId,
                null,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/employees/{userId}")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<IamEmployeeDetailView> getEmployeeDetail(@PathVariable Long userId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(roleDetailQueryService.getEmployeeDetail(context.tenantId(), userId));
    }

    @PostMapping("/employees")
    @RequirePermission(permissionCode = "iam:user:create", resourceCode = "iam:user", scope = DataScopeType.ALL)
    public WebResponse<IamEmployeeResponse> createEmployee(@RequestBody CreateIamEmployeeRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        io.saasforge.iam.core.user.IamUser user = employeeManagementService.createEmployee(new CreateIamEmployeeCommand(
                context,
                request.orgId(),
                request.positionId(),
                request.username(),
                request.mobile(),
                request.email(),
                request.password(),
                request.displayName()
        ));
        return WebResponse.success(IamEmployeeResponse.from(user, context.tenantId()));
    }

    @PutMapping("/employees/{userId}")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<IamEmployeeResponse> updateEmployee(
            @PathVariable Long userId,
            @RequestBody UpdateIamEmployeeRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        io.saasforge.iam.core.user.IamUser user = employeeManagementService.updateEmployee(new UpdateIamEmployeeCommand(
                context,
                userId,
                request.mobile(),
                request.email(),
                request.displayName()
        ));
        return WebResponse.success(IamEmployeeResponse.from(user, context.tenantId()));
    }

    @DeleteMapping("/employees/{userId}")
    @RequirePermission(permissionCode = "iam:org:delete", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<Void> deactivateEmployee(@PathVariable Long userId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        employeeManagementService.deactivateEmployee(context, userId);
        return WebResponse.success(null);
    }

    @GetMapping("/org-units/{orgId}/positions")
    @RequirePermission(permissionCode = "iam:role:read", resourceCode = "iam:role", scope = DataScopeType.ALL)
    public WebResponse<List<IamPosition>> listPositions(@PathVariable Long orgId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(managementService.listPositions(context.tenantId(), orgId));
    }

    @PostMapping("/org-members/switch")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<Void> switchOrgMember(@RequestBody SwitchOrgMemberRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.switchOrgMember(new SwitchOrgMemberCommand(
                context.tenantId(),
                request.userId(),
                request.sourceOrgId(),
                request.targetOrgId(),
                request.targetPositionId()
        ));
        return WebResponse.success(null);
    }

    @PutMapping("/employees/{userId}/organizations/{orgId}/primary")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<Void> setPrimaryOrgMember(@PathVariable Long userId, @PathVariable Long orgId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.setPrimaryOrgMember(new SetPrimaryOrgMemberCommand(context.tenantId(), userId, orgId));
        return WebResponse.success(null);
    }

    @DeleteMapping("/employees/{userId}/organizations/{orgId}")
    @RequirePermission(permissionCode = "iam:org:update", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<Void> removeOrgMember(@PathVariable Long userId, @PathVariable Long orgId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.removeOrgMember(new RemoveOrgMemberCommand(context.tenantId(), userId, orgId));
        return WebResponse.success(null);
    }

    @DeleteMapping("/org-units/{orgId}")
    @RequirePermission(permissionCode = "iam:org:delete", resourceCode = "iam:org", scope = DataScopeType.ALL)
    public WebResponse<Void> deleteOrgUnit(@PathVariable Long orgId, @RequestParam Long targetOrgId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        managementService.deleteOrgUnit(new DeleteOrgUnitCommand(context.tenantId(), orgId, targetOrgId));
        return WebResponse.success(null);
    }

    public record CreateOrgUnitRequest(
            Long parentId,
            String orgName,
            IamOrgType orgType,
            Long leaderUserId
    ) {
    }

    public record UpdateOrgUnitRequest(
            String orgName,
            IamOrgType orgType,
            Long leaderUserId
    ) {
    }

    public record CreatePositionRequest(
            Long orgId,
            String positionCode,
            String positionName,
            String description
    ) {
    }

    public record AssignOrgMemberRequest(
            Long orgId,
            Long userId,
            Long positionId,
            boolean primaryMember,
            boolean leader
    ) {
    }

    public record SwitchOrgMemberRequest(
            Long userId,
            Long sourceOrgId,
            Long targetOrgId,
            Long targetPositionId
    ) {
    }

    public record CreateIamEmployeeRequest(
            Long orgId,
            Long positionId,
            String username,
            String mobile,
            String email,
            String password,
            String displayName
    ) {
    }

    public record UpdateIamEmployeeRequest(String mobile, String email, String displayName) {
    }

    public record IamEmployeeResponse(
            Long tenantId,
            Long userId,
            io.saasforge.iam.core.user.IamUserType userType,
            String username,
            String mobile,
            String email,
            String displayName,
            io.saasforge.iam.core.user.IamUserStatus status,
            java.time.Instant createdAt,
            java.time.Instant updatedAt
    ) {
        private static IamEmployeeResponse from(io.saasforge.iam.core.user.IamUser user, Long tenantId) {
            return new IamEmployeeResponse(
                    tenantId,
                    user.userId(),
                    user.userType(),
                    user.username(),
                    user.mobile(),
                    user.email(),
                    user.displayName(),
                    user.status(),
                    user.createdAt(),
                    user.updatedAt()
            );
        }
    }
}
