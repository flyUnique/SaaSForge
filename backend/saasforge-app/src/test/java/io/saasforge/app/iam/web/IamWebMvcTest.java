package io.saasforge.app.iam.web;


import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.ApiKeyCreationResult;
import io.saasforge.iam.application.AssignOrgMemberCommand;
import io.saasforge.iam.application.AddRoleUsersCommand;
import io.saasforge.iam.application.CreateOrgUnitCommand;
import io.saasforge.iam.application.CreatePermissionCommand;
import io.saasforge.iam.application.CreateRoleCommand;
import io.saasforge.iam.application.DeleteRoleCommand;
import io.saasforge.iam.application.CreateIamUserCommand;
import io.saasforge.iam.application.DeleteOrgUnitCommand;
import io.saasforge.iam.application.IamEmployeeOrganizationMembershipView;
import io.saasforge.iam.application.IamEmployeeOrganizationPage;
import io.saasforge.iam.application.IamEmployeeOrganizationQuery;
import io.saasforge.iam.application.IamEmployeeOrganizationView;
import io.saasforge.iam.application.IamEmployeeManagementService;
import io.saasforge.iam.application.IamEmployeeDetailView;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.iam.application.IamOrganizationLeaderView;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamAccessOperationException;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamOrganizationManagementService;
import io.saasforge.iam.application.IamRoleDetailQueryService;
import io.saasforge.iam.application.IamRoleEmployeeQuery;
import io.saasforge.iam.application.IamRoleUserPage;
import io.saasforge.iam.application.IamRoleUserView;
import io.saasforge.iam.application.IamUserManagementService;
import io.saasforge.iam.application.IamRoleMenuPermissionService;
import io.saasforge.iam.core.access.IamPermissionArea;
import io.saasforge.iam.application.ReplaceRoleDataScopesCommand;
import io.saasforge.iam.application.ReplaceUserRolesCommand;
import io.saasforge.iam.application.RemoveOrgMemberCommand;
import io.saasforge.iam.application.RemoveRoleUserCommand;
import io.saasforge.iam.application.SetPrimaryOrgMemberCommand;
import io.saasforge.iam.application.SwitchOrgMemberCommand;
import io.saasforge.iam.application.CreateIamEmployeeCommand;
import io.saasforge.iam.application.UpdateIamEmployeeCommand;
import io.saasforge.iam.application.UpdateOrgUnitCommand;
import io.saasforge.iam.application.UpdatePermissionCommand;
import io.saasforge.iam.application.IamOrganizationUnitView;
import io.saasforge.iam.core.access.IamDataScope;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.access.IamRole;
import io.saasforge.iam.core.access.IamRoleStatus;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import io.saasforge.iam.core.organization.IamOrgMember;
import io.saasforge.iam.core.organization.IamOrgMemberStatus;
import io.saasforge.iam.core.organization.IamOrgStatus;
import io.saasforge.iam.core.organization.IamOrgType;
import io.saasforge.iam.core.organization.IamOrgUnit;
import io.saasforge.iam.core.organization.IamPosition;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                IamUserController.class,
                IamOrganizationController.class,
                IamAccessController.class,
                ApiKeyController.class
        },
        properties = {
                "saasforge.auth.token-secret=iam-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class IamWebMvcTest extends AbstractWebMvcSliceTest {

    @Test
    void roleListRejectsAnAuthenticatedCallerWithoutRoleReadPermission() throws Exception {
        when(authorizationPort.authorize(any(), any(AuthorizationRequest.class)))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing role read permission"));

        mockMvc.perform(get("/api/v1/iam/roles").header("Authorization", "Bearer " + token()))
                .andExpect(status().isForbidden());

        verify(accessManagementService, never()).listRoles(any());
    }

    @Test
    void permissionCatalogRejectsAnAuthenticatedCallerWithoutPermissionRead() throws Exception {
        when(authorizationPort.authorize(any(SecurityContext.class), any(AuthorizationRequest.class)))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission read"));

        mockMvc.perform(get("/api/v1/iam/permissions").header("Authorization", "Bearer " + token()))
                .andExpect(status().isForbidden());

        verify(accessManagementService, never()).listPermissions(any(), any(), any());
    }

    @Test
    void permissionCatalogDeclaresItsReadPermissionAndDataScope() throws Exception {
        when(accessManagementService.listPermissions(1L, 1L, IamPermissionType.API)).thenReturn(List.of());
        mockMvc.perform(get("/api/v1/iam/permissions").param("permissionType", "API")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());
        var request = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(SecurityContext.class), request.capture());
        assertThat(request.getValue()).isEqualTo(new AuthorizationRequest("iam:permission:read", "iam:permission", DataScopeType.ALL, 1L));
    }

    @MockitoBean
    private IamUserManagementService userManagementService;

    @MockitoBean
    private IamOrganizationManagementService organizationManagementService;

    @MockitoBean
    private IamEmployeeManagementService employeeManagementService;

    @MockitoBean
    private IamAccessManagementService accessManagementService;

    @MockitoBean
    private IamRoleDetailQueryService roleDetailQueryService;

    @MockitoBean
    private IamRoleMenuPermissionService menuPermissions;

    @Test
    void rolePermissionWritesRequireAnExplicitMenuArea() throws Exception {
        mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permissionIds\": []}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(accessManagementService);
    }

    @Test
    void rejectsMissingAndStaleRolePermissionRevisions() throws Exception {
        mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"area":"BUSINESS","permissionIds":[]}
                                """))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(menuPermissions);
        org.mockito.Mockito.doThrow(IamAccessOperationException.rolePermissionsChanged())
                .when(menuPermissions).replace(any(), eq(5001L), eq(IamPermissionArea.BUSINESS), eq(List.of()), eq("old"));
        mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"area":"BUSINESS","permissionIds":[],"expectedRevision":"old"}
                                """))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IAM_ROLE_PERMISSIONS_CHANGED"));
    }

    @Test
    void scopedRolePermissionQueryUsesTheAuthenticatedAppAndTenant() throws Exception {
        when(menuPermissions.read(any(), eq(5001L), eq(IamPermissionArea.BUSINESS)))
                .thenReturn(new io.saasforge.iam.application.IamRoleMenuPermissionView(
                        IamPermissionArea.BUSINESS, List.of(), List.of(), List.of(), "snapshot"));
        mockMvc.perform(get("/api/v1/iam/roles/5001/menu-permissions").param("area", "BUSINESS")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.area").value("BUSINESS"));
        var captured = ArgumentCaptor.forClass(SecurityContext.class);
        verify(menuPermissions).read(captured.capture(), eq(5001L), eq(IamPermissionArea.BUSINESS));
        assertThat(captured.getValue().appId()).isEqualTo(1L);
        assertThat(captured.getValue().tenantId()).isEqualTo(1L);
    }

    @Test
    void menuGrantRequestsRejectUnknownAreasAndClientContextOverrides() throws Exception {
        for (String body : List.of("{\"area\":\"ALL\",\"permissionIds\":[],\"expectedRevision\":\"snapshot\"}",
                "{\"area\":\"BUSINESS\",\"permissionIds\":[],\"expectedRevision\":\"snapshot\",\"tenantId\":2}",
                "{\"area\":\"BUSINESS\",\"permissionIds\":[],\"expectedRevision\":\"snapshot\",\"appId\":2}",
                "{\"area\":\"BUSINESS\",\"permissionIds\":[],\"expectedRevision\":\"snapshot\",\"actorId\":2}")) {
            mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                            .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        org.mockito.Mockito.verifyNoInteractions(menuPermissions);
    }

    @Test
    void permissionRequestsRejectClientSuppliedAuditIdentities() throws Exception {
        when(accessManagementService.createPermission(any(), any())).thenReturn(permission());
        mockMvc.perform(post("/api/v1/iam/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"permissionCode":"fixture:permission:read","permissionName":"Read","permissionType":"API",
                                 "resourceCode":"fixture:permission","actionCode":"read","createdBy":999999}
                                """))
                .andExpect(status().isBadRequest());
        verify(accessManagementService, never()).createPermission(any(), any(CreatePermissionCommand.class));
    }

    @Test
    void managesDepartmentsAndEmployeesWithinCurrentTenant() throws Exception {
        when(organizationManagementService.createOrgUnit(any())).thenReturn(orgUnit());
        when(organizationManagementService.assignOrgMember(any())).thenReturn(orgMember());
        when(organizationManagementService.listOrgMembers(1L, 2002L))
                .thenReturn(List.of(orgMember()));

        mockMvc.perform(post("/api/v1/iam/org-units")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "parentId": 2001,
                                  "orgCode": "ops",
                                  "orgName": "Operations",
                                  "orgType": "DEPARTMENT",
                                  "sortNo": 10
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orgId").value("2002"))
                .andExpect(jsonPath("$.data.tenantId").value("1"));

        mockMvc.perform(post("/api/v1/iam/org-members")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orgId": 2002,
                                  "userId": 1001,
                                  "positionId": 3001,
                                  "primaryMember": true,
                                  "leader": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value("4001"))
                .andExpect(jsonPath("$.data.userId").value("1001"));

        mockMvc.perform(get("/api/v1/iam/org-units/2002/members")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].memberId").value("4001"));

        verify(organizationManagementService).createOrgUnit(any(CreateOrgUnitCommand.class));
        verify(organizationManagementService).assignOrgMember(any(AssignOrgMemberCommand.class));
    }

    @Test
    void managesOrganizationEmployeesThroughTheCurrentTenant() throws Exception {
        when(organizationManagementService.listOrgUnitViews(1L)).thenReturn(List.of(orgUnitView()));
        when(organizationManagementService.listEmployees(new IamEmployeeOrganizationQuery(1L, 2002L, null, 1, 20)))
                .thenReturn(employeePage());
        when(organizationManagementService.listPositions(1L, 2003L)).thenReturn(List.of(position()));

        mockMvc.perform(get("/api/v1/iam/org-units")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].orgId").value("2002"))
                .andExpect(jsonPath("$.data[0].leader.userId").value("1001"))
                .andExpect(jsonPath("$.data[0].leader.displayName").value("Admin"));

        mockMvc.perform(get("/api/v1/iam/employees")
                        .param("orgId", "2002")
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].organizationMemberships[1].orgId").value("2003"))
                .andExpect(jsonPath("$.data.total").value("1"));

        mockMvc.perform(get("/api/v1/iam/org-units/2003/positions")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].positionId").value("3001"));

        mockMvc.perform(post("/api/v1/iam/org-members/switch")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userId": 1001,
                                  "sourceOrgId": 2002,
                                  "targetOrgId": 2003,
                                  "targetPositionId": 3001
                                }
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/iam/org-units/2002")
                        .param("targetOrgId", "2003")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/iam/employees/1001/organizations/2003/primary")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/iam/employees/1001/organizations/2002")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        ArgumentCaptor<SwitchOrgMemberCommand> switchCaptor = ArgumentCaptor.forClass(SwitchOrgMemberCommand.class);
        verify(organizationManagementService).switchOrgMember(switchCaptor.capture());
        assertThat(switchCaptor.getValue()).isEqualTo(new SwitchOrgMemberCommand(1L, 1001L, 2002L, 2003L, 3001L));
        ArgumentCaptor<DeleteOrgUnitCommand> deleteCaptor = ArgumentCaptor.forClass(DeleteOrgUnitCommand.class);
        verify(organizationManagementService).deleteOrgUnit(deleteCaptor.capture());
        assertThat(deleteCaptor.getValue()).isEqualTo(new DeleteOrgUnitCommand(1L, 2002L, 2003L));
        ArgumentCaptor<SetPrimaryOrgMemberCommand> setPrimaryCaptor = ArgumentCaptor.forClass(SetPrimaryOrgMemberCommand.class);
        verify(organizationManagementService).setPrimaryOrgMember(setPrimaryCaptor.capture());
        assertThat(setPrimaryCaptor.getValue()).isEqualTo(new SetPrimaryOrgMemberCommand(1L, 1001L, 2003L));
        ArgumentCaptor<RemoveOrgMemberCommand> removeCaptor = ArgumentCaptor.forClass(RemoveOrgMemberCommand.class);
        verify(organizationManagementService).removeOrgMember(removeCaptor.capture());
        assertThat(removeCaptor.getValue()).isEqualTo(new RemoveOrgMemberCommand(1L, 1001L, 2002L));
    }

    @Test
    void updatesOrganizationProfileWithinCurrentTenant() throws Exception {
        when(organizationManagementService.updateOrgUnit(any())).thenReturn(orgUnit());

        mockMvc.perform(put("/api/v1/iam/org-units/2002")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orgName": "Client Success",
                                  "orgType": "DEPARTMENT",
                                  "leaderUserId": 1001
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orgId").value("2002"))
                .andExpect(jsonPath("$.data.tenantId").value("1"));

        ArgumentCaptor<UpdateOrgUnitCommand> captor = ArgumentCaptor.forClass(UpdateOrgUnitCommand.class);
        verify(organizationManagementService).updateOrgUnit(captor.capture());
        assertThat(captor.getValue()).isEqualTo(new UpdateOrgUnitCommand(
                1L,
                2002L,
                "Client Success",
                IamOrgType.DEPARTMENT,
                1001L
        ));
    }

    @Test
    void readsEmployeeDetailWithinCurrentTenant() throws Exception {
        IamEmployeeOrganizationView employee = employeePage().items().getFirst();
        when(roleDetailQueryService.getEmployeeDetail(1L, 1001L))
                .thenReturn(new IamEmployeeDetailView(employee, List.of(role())));

        mockMvc.perform(get("/api/v1/iam/employees/1001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employee.userId").value("1001"))
                .andExpect(jsonPath("$.data.employee.organizationMemberships[0].orgId").value("2002"))
                .andExpect(jsonPath("$.data.employee.organizationMemberships[1].orgId").value("2003"))
                .andExpect(jsonPath("$.data.roles[0].roleId").value("5001"));

        verify(roleDetailQueryService).getEmployeeDetail(1L, 1001L);
    }

    @Test
    void createsUpdatesAndDeactivatesOrganizationEmployeesWithinCurrentTenant() throws Exception {
        when(employeeManagementService.createEmployee(any())).thenReturn(iamUser());
        when(employeeManagementService.updateEmployee(any())).thenReturn(iamUser());

        mockMvc.perform(post("/api/v1/iam/employees")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "orgId": 2002,
                                  "positionId": 3001,
                                  "username": "ops",
                                  "password": "secret",
                                  "displayName": "Ops User"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("1003"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        mockMvc.perform(put("/api/v1/iam/employees/1003")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "mobile": "13900000000",
                                  "email": "ops@example.com",
                                  "displayName": "Ops Updated"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("1003"));

        mockMvc.perform(delete("/api/v1/iam/employees/1003")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        ArgumentCaptor<CreateIamEmployeeCommand> createCaptor = ArgumentCaptor.forClass(CreateIamEmployeeCommand.class);
        verify(employeeManagementService).createEmployee(createCaptor.capture());
        assertThat(createCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(createCaptor.getValue().orgId()).isEqualTo(2002L);
        assertThat(createCaptor.getValue().positionId()).isEqualTo(3001L);
        ArgumentCaptor<UpdateIamEmployeeCommand> updateCaptor = ArgumentCaptor.forClass(UpdateIamEmployeeCommand.class);
        verify(employeeManagementService).updateEmployee(updateCaptor.capture());
        assertThat(updateCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(updateCaptor.getValue().userId()).isEqualTo(1003L);
        assertThat(updateCaptor.getValue().mobile()).isEqualTo("13900000000");
        assertThat(updateCaptor.getValue().email()).isEqualTo("ops@example.com");
        assertThat(updateCaptor.getValue().displayName()).isEqualTo("Ops Updated");
        verify(employeeManagementService).deactivateEmployee(any(SecurityContext.class), org.mockito.ArgumentMatchers.eq(1003L));
    }

    @Test
    void managesRolesPermissionsAndGrantsWithinCurrentTenant() throws Exception {
        when(accessManagementService.createRole(any())).thenReturn(role());
        when(accessManagementService.createPermission(any(), any())).thenReturn(permission());

        mockMvc.perform(post("/api/v1/iam/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "roleCode": "OPERATIONS",
                                  "roleName": "Operations",
                                  "userType": "INTERNAL",
                                  "description": "operations role"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roleId").value("5001"))
                .andExpect(jsonPath("$.data.tenantId").value("1"));

        mockMvc.perform(post("/api/v1/iam/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "permissionCode": "order:order:read",
                                  "permissionName": "Read Orders",
                                  "permissionType": "API",
                                  "resourceCode": "order:order",
                                  "actionCode": "read"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissionId").value("6001"))
                .andExpect(jsonPath("$.data.permissionCode").value("order:order:read"));

        when(accessManagementService.updatePermission(any(), any())).thenReturn(permission());
        mockMvc.perform(put("/api/v1/iam/permissions/6001")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "permissionCode": "order:order:read",
                                  "permissionName": "Read Orders",
                                  "permissionType": "API",
                                  "resourceCode": "order:order",
                                  "actionCode": "read"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissionId").value("6001"));

        when(accessManagementService.listPermissions(1L, 1L, IamPermissionType.BUTTON)).thenReturn(List.of(permission()));
        mockMvc.perform(get("/api/v1/iam/permissions")
                        .param("permissionType", "BUTTON")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].permissionId").value("6001"));

        mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "area": "BUSINESS", "permissionIds": [6001], "expectedRevision": "snapshot"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(post("/api/v1/iam/users/1001/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "roleIds": [5001]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(accessManagementService).createRole(any(CreateRoleCommand.class));
        verify(accessManagementService).createPermission(any(), any(CreatePermissionCommand.class));
        verify(accessManagementService).updatePermission(any(), any(UpdatePermissionCommand.class));
        verify(accessManagementService).listPermissions(1L, 1L, IamPermissionType.BUTTON);
        verify(menuPermissions).replace(any(SecurityContext.class), eq(5001L), eq(IamPermissionArea.BUSINESS), eq(List.of(6001L)), eq("snapshot"));
        verify(accessManagementService).replaceUserRoles(any(ReplaceUserRolesCommand.class));

        mockMvc.perform(delete("/api/v1/iam/roles/5001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(accessManagementService).deleteRole(any(SecurityContext.class), eq(new DeleteRoleCommand(1L, 5001L)));
    }

    @Test
    void readsRoleEmployeesAndAssignedPermissionsWithinCurrentTenant() throws Exception {
        when(roleDetailQueryService.listEmployees(new IamRoleEmployeeQuery(1L, 5001L, 1, 20)))
                .thenReturn(employeePage());
        when(roleDetailQueryService.listPermissionIds(1L, 5001L)).thenReturn(List.of(6001L));

        mockMvc.perform(get("/api/v1/iam/roles/5001/employees")
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("1001"))
                .andExpect(jsonPath("$.data.total").value("1"));

        mockMvc.perform(get("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value("6001"));
    }

    @Test
    void managesRoleDataScopesWithinCurrentTenant() throws Exception {
        when(roleDetailQueryService.listDataScopes(1L)).thenReturn(List.of(new IamDataScope(
                8001L, 1L, "order:order", DataScopeType.DEPARTMENT, null, null, "department orders"
        )));
        when(roleDetailQueryService.listRoleDataScopeIds(1L, 5001L)).thenReturn(List.of(8001L));

        mockMvc.perform(get("/api/v1/iam/data-scopes")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].dataScopeId").value("8001"))
                .andExpect(jsonPath("$.data[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data[0].resourceCode").value("order:order"));

        mockMvc.perform(get("/api/v1/iam/roles/5001/data-scopes")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0]").value("8001"));

        mockMvc.perform(put("/api/v1/iam/roles/5001/data-scopes")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dataScopeIds": ["8002"], "expectedDataScopeIds": ["8001"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(roleDetailQueryService).listDataScopes(1L);
        verify(roleDetailQueryService).listRoleDataScopeIds(1L, 5001L);
        verify(accessManagementService).replaceRoleDataScopes(any(SecurityContext.class),
                eq(new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8002L), List.of(8001L)))
        );
        ArgumentCaptor<AuthorizationRequest> authorizationCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(3)).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsExactly("iam:role:read", "iam:role:read", "iam:role:grant-permission");
    }

    @Test
    void rejectsRoleDataScopeChangesWithoutAnExplicitSnapshot() throws Exception {
        for (String body : List.of("{\"dataScopeIds\":[]}",
                "{\"dataScopeIds\":[],\"expectedDataScopeIds\":[],\"actorId\":9}",
                "{\"dataScopeIds\":[],\"expectedDataScopeIds\":[],\"sourceAppId\":9}",
                "{\"dataScopeIds\":[],\"expectedDataScopeIds\":null}",
                "{\"dataScopeIds\":[],\"expectedDataScopeIds\":[null]}",
                "{\"expectedDataScopeIds\":[]}")) {
            mockMvc.perform(put("/api/v1/iam/roles/5001/data-scopes")
                            .header("Authorization", "Bearer " + token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        verify(accessManagementService, never()).replaceRoleDataScopes(any(SecurityContext.class), any());
    }

    @Test
    void returnsConflictWhenTheReviewedRoleDataScopeSetHasChanged() throws Exception {
        doThrow(IamAccessOperationException.roleDataScopesChanged())
                .when(accessManagementService).replaceRoleDataScopes(any(SecurityContext.class),
                        eq(new ReplaceRoleDataScopesCommand(1L, 5001L, List.of(8001L), List.of())));

        mockMvc.perform(put("/api/v1/iam/roles/5001/data-scopes")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dataScopeIds": ["8001"], "expectedDataScopeIds": []}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IAM_ROLE_DATA_SCOPES_CHANGED"));
    }

    @Test
    void listsRoleUsersAndAssignableUsersWithKeywordPaginationAndStringIds() throws Exception {
        IamRoleUserPage page = roleUserPage();
        when(roleDetailQueryService.listRoleUsers(1L, 5001L, "alice", 2, 10)).thenReturn(page);
        when(roleDetailQueryService.listAssignableRoleUsers(1L, 5001L, "ops", 1, 20)).thenReturn(page);

        mockMvc.perform(get("/api/v1/iam/roles/5001/users")
                        .param("keyword", "alice")
                        .param("pageNo", "2")
                        .param("pageSize", "10")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("1001"))
                .andExpect(jsonPath("$.data.total").value("1"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10));

        mockMvc.perform(get("/api/v1/iam/roles/5001/assignable-users")
                        .param("keyword", "ops")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("1001"))
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20));

        verify(roleDetailQueryService).listRoleUsers(1L, 5001L, "alice", 2, 10);
        verify(roleDetailQueryService).listAssignableRoleUsers(1L, 5001L, "ops", 1, 20);
        ArgumentCaptor<AuthorizationRequest> authorizationCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(2)).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsOnly("iam:role:read");
    }

    @Test
    void addsAndRemovesRoleUsersIdempotentlyWithinCurrentTenant() throws Exception {
        mockMvc.perform(post("/api/v1/iam/roles/5001/users")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userIds": [1001, 1001]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(delete("/api/v1/iam/roles/5001/users/1001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<AddRoleUsersCommand> addCaptor = ArgumentCaptor.forClass(AddRoleUsersCommand.class);
        verify(accessManagementService).addRoleUsers(addCaptor.capture());
        assertThat(addCaptor.getValue()).isEqualTo(new AddRoleUsersCommand(1L, 5001L, List.of(1001L, 1001L)));
        verify(accessManagementService).removeRoleUser(new RemoveRoleUserCommand(1L, 5001L, 1001L));
        ArgumentCaptor<AuthorizationRequest> authorizationCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(2)).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsOnly("iam:user:grant-role");
    }

    @Test
    void exposesRoleUserTypeMismatchAndLastSuperAdminErrors() throws Exception {
        doThrow(IamAccessOperationException.roleUserTypeMismatch(5001L, 1002L))
                .when(accessManagementService).addRoleUsers(any(AddRoleUsersCommand.class));
        doThrow(IamAccessOperationException.lastSuperAdminRequired())
                .when(accessManagementService).removeRoleUser(any(RemoveRoleUserCommand.class));

        mockMvc.perform(post("/api/v1/iam/roles/5001/users")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"userIds": [1002]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IAM_ROLE_USER_TYPE_MISMATCH"));

        mockMvc.perform(delete("/api/v1/iam/roles/5000/users/1000")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IAM_LAST_SUPER_ADMIN_REQUIRED"));
    }

    @Test
    void rejectsDeletingRoleThatStillHasAssignedUsers() throws Exception {
        doThrow(IamAccessOperationException.roleInUse(5001L))
                .when(accessManagementService).deleteRole(any(SecurityContext.class), any(DeleteRoleCommand.class));

        mockMvc.perform(delete("/api/v1/iam/roles/5001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IAM_ROLE_IN_USE"));
    }

    @Test
    void legacyUserRoleReplacementExposesTypeAndLastSuperAdminErrors() throws Exception {
        doThrow(
                IamAccessOperationException.roleUserTypeMismatch(5001L, 1002L),
                IamAccessOperationException.lastSuperAdminRequired()
        ).when(accessManagementService).replaceUserRoles(any(ReplaceUserRolesCommand.class));

        mockMvc.perform(post("/api/v1/iam/users/1002/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleIds": [5001]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IAM_ROLE_USER_TYPE_MISMATCH"));

        mockMvc.perform(post("/api/v1/iam/users/1000/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleIds": []}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IAM_LAST_SUPER_ADMIN_REQUIRED"));
    }

    @Test
    void rejectsRoleDetailReadWithoutRoleManagePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/iam/roles/5001/employees")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void rejectsRolePermissionReplacementWithoutRoleManagePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/iam/roles/5001/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"area": "BUSINESS", "permissionIds": [6001], "expectedRevision": "snapshot"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    @Test
    void rejectsRoleManagementWritesWithoutTheirRequiredPermissions() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/iam/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleCode": "OPERATIONS", "roleName": "Operations", "userType": "INTERNAL"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/iam/permissions")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "permissionCode": "iam:test:manage",
                                  "permissionName": "Test permission",
                                  "permissionType": "BUTTON",
                                  "resourceCode": "iam",
                                  "actionCode": "test"
                                }
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/iam/users/1001/roles")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleIds": [5001]}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/iam/roles/5001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isForbidden());

        verify(accessManagementService, never()).createRole(any(CreateRoleCommand.class));
        verify(accessManagementService, never()).createPermission(any(), any(CreatePermissionCommand.class));
        verify(accessManagementService, never()).replaceUserRoles(any(ReplaceUserRolesCommand.class));
        verify(accessManagementService, never()).deleteRole(any(SecurityContext.class), any(DeleteRoleCommand.class));
    }

    @Test
    void createsUserWithinAuthenticatedTenantWithoutExposingPasswordHash() throws Exception {
        when(userManagementService.createUser(any())).thenReturn(iamUser());

        mockMvc.perform(post("/api/v1/iam/users")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userType": "INTERNAL",
                                  "username": "ops",
                                  "mobile": "13900000000",
                                  "email": "ops@example.com",
                                  "password": "secret",
                                  "displayName": "Ops User"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tenantId").value("1"))
                .andExpect(jsonPath("$.data.userId").value("1003"))
                .andExpect(jsonPath("$.data.displayName").value("Ops User"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        ArgumentCaptor<CreateIamUserCommand> commandCaptor = ArgumentCaptor.forClass(CreateIamUserCommand.class);
        verify(userManagementService).createUser(commandCaptor.capture());
        assertThat(commandCaptor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(commandCaptor.getValue().username()).isEqualTo("ops");

        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getValue().permissionCode()).isEqualTo("iam:user:create");
        assertThat(authorizationCaptor.getValue().resourceCode()).isEqualTo("iam");
        assertThat(authorizationCaptor.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void rejectsUserCreationWithoutPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/iam/users")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userType": "INTERNAL",
                                  "username": "ops",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verify(userManagementService, never()).createUser(any());
    }

    @Test
    void rejectsUserCreationWithoutAuthenticatedIdentity() throws Exception {
        mockMvc.perform(post("/api/v1/iam/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userType": "INTERNAL",
                                  "username": "ops",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_UNAUTHORIZED"));

        verify(userManagementService, never()).createUser(any());
    }

    @Test
    void rejectsPreviouslyIssuedTokenAfterTenantMembershipIsRevoked() throws Exception {
        String token = token();
        when(authenticationService.createSecurityContext(
                eq(1001L),
                eq(1L),
                any(io.saasforge.security.AppContext.class)
        ))
                .thenThrow(new IamTenantAccessDeniedException());

        mockMvc.perform(get("/api/v1/iam/org-units")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_TENANT_DENIED"));

        verify(organizationManagementService, never()).listOrgUnitViews(any());
    }

    @Test
    void rejectsUserCreationWithApiKeyAuthentication() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeySecurityContext());

        mockMvc.perform(post("/api/v1/iam/users")
                        .header("Authorization", "ApiKey lex_key_raw_once")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userType": "INTERNAL",
                                  "username": "ops",
                                  "password": "secret"
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verify(userManagementService, never()).createUser(any());
    }

    @Test
    void managesOwnApiKeysUnderAdminApi() throws Exception {
        when(apiKeyApplicationService.listUserApiKeys(1L, 1L, 1001L)).thenReturn(List.of(apiKey()));
        when(apiKeyApplicationService.getUserApiKey(1L, 1L, 1001L, 9001L)).thenReturn(apiKey());
        when(apiKeyApplicationService.createApiKey(any())).thenReturn(new ApiKeyCreationResult(apiKey(), "lex_key_raw_once"));
        when(apiKeyApplicationService.updateApiKey(any())).thenReturn(apiKey());
        when(apiKeyApplicationService.resetApiKey(any())).thenReturn(new ApiKeyCreationResult(apiKey(), "lex_key_reset_once"));

        mockMvc.perform(get("/api/v1/security/api-keys")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].apiKeyId").value("9001"))
                .andExpect(jsonPath("$.data[0].keyLast4").value("once"));

        mockMvc.perform(post("/api/v1/security/api-keys")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "keyName": "Channel sync",
                                  "keyType": "NO_EXPIRY",
                                  "scenarioCode": "CHANNEL_SYNC",
                                  "noExpiryReason": "stable channel integration",
                                  "permissionCodes": ["order:order:read"],
                                  "allowedIpCidrs": ["203.0.113.0/24"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rawApiKey").value("lex_key_raw_once"))
                .andExpect(jsonPath("$.data.apiKey.apiKeyId").value("9001"))
                .andExpect(jsonPath("$.data.apiKey.keyHash").doesNotExist());

        mockMvc.perform(get("/api/v1/security/api-keys/9001")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.apiKeyId").value("9001"));

        mockMvc.perform(patch("/api/v1/security/api-keys/9001")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "keyName": "Channel sync updated",
                                  "permissionCodes": ["order:order:read"],
                                  "allowedIpCidrs": ["203.0.113.10/32"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.apiKeyId").value("9001"));

        mockMvc.perform(post("/api/v1/security/api-keys/9001/reset")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rawApiKey").value("lex_key_reset_once"))
                .andExpect(jsonPath("$.data.apiKey.keyHash").doesNotExist());

        mockMvc.perform(patch("/api/v1/security/api-keys/9001/disable")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(patch("/api/v1/security/api-keys/9001/enable")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(patch("/api/v1/security/api-keys/9001/revoke")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<io.saasforge.iam.application.CreateApiKeyCommand> createCaptor =
                ArgumentCaptor.forClass(io.saasforge.iam.application.CreateApiKeyCommand.class);
        verify(apiKeyApplicationService).createApiKey(createCaptor.capture());
        assertThat(createCaptor.getValue().appId()).isEqualTo(1L);
    }

    @Test
    void disablesApiKeyWithSelfUpdatePermissionContract() throws Exception {
        mockMvc.perform(patch("/api/v1/security/api-keys/9001/disable")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk());

        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getValue().permissionCode()).isEqualTo("iam:api-key:self-update");
        assertThat(authorizationCaptor.getValue().resourceCode()).isEqualTo("iam");
        assertThat(authorizationCaptor.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
        verify(apiKeyApplicationService).disableApiKey(1L, 1L, 9001L, 1001L);
    }

    @Test
    void apiKeyAuthenticationCannotManageApiKeys() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeySecurityContext());

        mockMvc.perform(get("/api/v1/security/api-keys")
                .header("Authorization", "ApiKey lex_key_raw_once"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));
    }

    private String token() {
        return token(securityContext());
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of(
                        "iam:org:*",
                        "iam:role:*",
                        "iam:permission:*",
                        "iam:user:create",
                        "iam:api-key:self-read",
                        "iam:api-key:self-create",
                        "iam:api-key:self-update",
                        "iam:api-key:self-reset",
                        "iam:api-key:self-revoke"
                ),
                List.of(new SecurityDataScope("iam", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        );
    }

    private SecurityContext apiKeySecurityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("iam:api-key:self-read"),
                List.of(new SecurityDataScope("iam", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1",
                AuthenticationMethod.API_KEY
        );
    }

    private static IamUser iamUser() {
        Instant now = Instant.parse("2026-07-10T00:00:00Z");
        return new IamUser(
                1003L,
                IamUserType.INTERNAL,
                "ops",
                "13900000000",
                "ops@example.com",
                "hashed-secret",
                "Ops User",
                IamUserStatus.ACTIVE,
                false,
                null,
                now,
                now,
                MetadataMaintenanceActor.system("test:IamWebMvcTest"),
                MetadataMaintenanceActor.system("test:IamWebMvcTest"),
                0L);
    }

    private static IamOrgUnit orgUnit() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamOrgUnit(
                1L,
                2002L,
                2001L,
                "ops",
                "Operations",
                IamOrgType.DEPARTMENT,
                "/2001/2002",
                1,
                10,
                null,
                IamOrgStatus.ACTIVE,
                now,
                now
        );
    }

    private static IamOrgMember orgMember() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamOrgMember(
                1L,
                4001L,
                2002L,
                1001L,
                3001L,
                true,
                true,
                IamOrgMemberStatus.ACTIVE,
                now,
                null,
                now,
                now
        );
    }

    private static IamOrganizationUnitView orgUnitView() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamOrganizationUnitView(
                1L,
                2002L,
                2001L,
                "ops",
                "Operations",
                IamOrgType.DEPARTMENT,
                "/2001/2002",
                1,
                10,
                new IamOrganizationLeaderView(1001L, "Admin", "admin"),
                IamOrgStatus.ACTIVE,
                now,
                now
        );
    }

    private static IamEmployeeOrganizationPage employeePage() {
        IamEmployeeOrganizationMembershipView primaryMembership = new IamEmployeeOrganizationMembershipView(
                2002L,
                "Operations",
                3001L,
                "Operations Officer",
                true,
                false
        );
        IamEmployeeOrganizationMembershipView secondaryMembership = new IamEmployeeOrganizationMembershipView(
                2003L,
                "Compliance",
                null,
                null,
                false,
                false
        );
        return new IamEmployeeOrganizationPage(List.of(new IamEmployeeOrganizationView(
                1001L,
                "admin",
                "13900000000",
                "admin@example.com",
                "Admin",
                IamUserStatus.ACTIVE,
                List.of(primaryMembership, secondaryMembership),
                primaryMembership
        )), 1L);
    }

    private static IamRoleUserPage roleUserPage() {
        return new IamRoleUserPage(List.of(new IamRoleUserView(
                1001L,
                "alice",
                "Alice",
                IamUserType.INTERNAL,
                IamUserStatus.ACTIVE,
                "Operations"
        )), 1L);
    }

    private static IamPosition position() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamPosition(
                1L,
                3001L,
                "ops-officer",
                "Operations Officer",
                2003L,
                IamOrgStatus.ACTIVE,
                null,
                now,
                now
        );
    }

    private static IamRole role() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamRole(
                1L,
                5001L,
                "OPERATIONS",
                "Operations",
                IamUserType.INTERNAL,
                IamRoleStatus.ACTIVE,
                "operations role",
                now,
                now
        );
    }

    private static IamPermission permission() {
        Instant now = Instant.parse("2026-07-07T00:00:00Z");
        return new IamPermission(
                1L,
                1L,
                MetadataScope.TENANT,
                6001L,
                "order:order:read",
                "Read Orders",
                IamPermissionType.API,
                "order:order",
                "read",
                IamPermissionStatus.ACTIVE,
                false,
                IamApiKeyPermissionRiskLevel.FORBIDDEN,
                null,
                now,
                now
        , MetadataMaintenanceActor.system("fixture:IamWebMvcTest"), MetadataMaintenanceActor.system("fixture:IamWebMvcTest"), 0L);
    }

    private static IamApiKey apiKey() {
        Instant now = Instant.parse("2026-07-09T00:00:00Z");
        return new IamApiKey(
                1L,
                1L,
                9001L,
                1001L,
                "Channel sync",
                "lex_key_prefix",
                "once",
                "hash-value",
                IamApiKeyType.NO_EXPIRY,
                "CHANNEL_SYNC",
                "stable channel integration",
                IamApiKeyStatus.ACTIVE,
                Set.of("order:order:read"),
                Set.of("203.0.113.0/24"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                0,
                null,
                1001L,
                now,
                now,
                null,
                null
        );
    }
}
