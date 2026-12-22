package io.saasforge.app.iam.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.BindManagedTenantUsersCommand;
import io.saasforge.iam.application.CreateManagedTenantCommand;
import io.saasforge.iam.application.DeleteManagedTenantCommand;
import io.saasforge.iam.application.IamManagedTenantAppView;
import io.saasforge.iam.application.IamManagedTenantUserCandidatePage;
import io.saasforge.iam.application.IamManagedTenantUserCandidateView;
import io.saasforge.iam.application.IamManagedTenantUserView;
import io.saasforge.iam.application.IamManagedTenantView;
import io.saasforge.iam.application.IamTenantManagementException;
import io.saasforge.iam.application.IamTenantManagementService;
import io.saasforge.iam.application.UnbindManagedTenantUserCommand;
import io.saasforge.iam.application.UpdateManagedTenantCommand;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.tenant.IamTenantIsolationMode;
import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamTenantCandidate;
import io.saasforge.iam.port.IamTenantCandidatePage;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = IamTenantManagementController.class,
        properties = {
                "saasforge.auth.token-secret=iam-tenant-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class IamTenantManagementWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private IamTenantManagementService tenantManagementService;

    @Test
    void tenantCandidatesRequireExistingReadPermission() throws Exception {
        when(authorizationPort.authorize(any(), any())).thenReturn(PermissionDecision.denied("ACCESS_DENIED", "denied"));

        mockMvc.perform(get("/api/v1/iam/tenants/candidates")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isForbidden());
    }

    @Test
    void tenantCandidatesReturnPagedStringIdsAndIgnoreClientAppOverride() throws Exception {
        when(tenantManagementService.searchTenantCandidates(any(), eq("Acme"), eq(List.of(2098227000000000002L)), eq(2), eq(20)))
                .thenReturn(new IamTenantCandidatePage(List.of(new IamTenantCandidate(2098227000000000002L, "acme", "Acme", false)), 21));

        mockMvc.perform(get("/api/v1/iam/tenants/candidates")
                        .param("keyword", "Acme").param("ids", "2098227000000000002")
                        .param("pageNo", "2").param("pageSize", "20").param("appId", "999")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].tenantId").value("2098227000000000002"))
                .andExpect(jsonPath("$.data.items[0].available").value(false))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        var captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(tenantManagementService).searchTenantCandidates(captor.capture(), eq("Acme"), eq(List.of(2098227000000000002L)), eq(2), eq(20));
        assertThat(captor.getValue().appContext().appId()).isEqualTo(adminTenantContext().appContext().appId());
    }

    @Test
    void listsTenantsAndAppsForAdminTenantWithStringIds() throws Exception {
        when(tenantManagementService.listTenants(any())).thenReturn(List.of(sampleTenant()));
        when(tenantManagementService.listApps(any())).thenReturn(List.of(
                new IamApp(10L, "platform", "Platform Console", "ACTIVE")
        ));

        mockMvc.perform(get("/api/v1/iam/tenants")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].tenantId").value("1"))
                .andExpect(jsonPath("$.data[0].tenantCode").value("admin"))
                .andExpect(jsonPath("$.data[0].tenantType").value("ADMIN"))
                .andExpect(jsonPath("$.data[0].builtin").value(true))
                .andExpect(jsonPath("$.data[0].apps[0].appId").value("10"));

        mockMvc.perform(get("/api/v1/iam/apps")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].appId").value("10"))
                .andExpect(jsonPath("$.data[0].appCode").value("platform"));

        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(2))
                .authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsOnly("iam:tenant:read");
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::resourceCode)
                .containsOnly("iam:tenant");
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::requiredScope)
                .containsOnly(DataScopeType.ALL);
    }

    @Test
    void createsUpdatesAndDeletesManagedTenantsWithoutClientUserId() throws Exception {
        when(tenantManagementService.createTenant(any(), any())).thenReturn(sampleCreatedTenant());
        when(tenantManagementService.updateTenant(any(), any())).thenReturn(sampleCreatedTenant());

        mockMvc.perform(post("/api/v1/iam/tenants")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantCode": "platform-hk",
                                  "tenantName": "HK Platform",
                                  "tenantType": "PLATFORM",
                                  "status": "ACTIVE",
                                  "appIds": ["10"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("2001"))
                .andExpect(jsonPath("$.data.tenantCode").value("platform-hk"));

        mockMvc.perform(put("/api/v1/iam/tenants/2001")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantName": "HK Platform Updated",
                                  "tenantType": "ORGANIZATION",
                                  "status": "DISABLED",
                                  "appIds": ["10", "11"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(delete("/api/v1/iam/tenants/2001")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<CreateManagedTenantCommand> createCaptor =
                ArgumentCaptor.forClass(CreateManagedTenantCommand.class);
        verify(tenantManagementService).createTenant(any(), createCaptor.capture());
        assertThat(createCaptor.getValue().operatorUserId()).isEqualTo(1001L);
        assertThat(createCaptor.getValue().tenantCode()).isEqualTo("platform-hk");
        assertThat(createCaptor.getValue().tenantName()).isEqualTo("HK Platform");
        assertThat(createCaptor.getValue().tenantType()).isEqualTo(IamTenantType.PLATFORM);
        assertThat(createCaptor.getValue().status()).isEqualTo(IamTenantStatus.ACTIVE);
        assertThat(createCaptor.getValue().appIds()).containsExactly(10L);

        ArgumentCaptor<UpdateManagedTenantCommand> updateCaptor =
                ArgumentCaptor.forClass(UpdateManagedTenantCommand.class);
        verify(tenantManagementService).updateTenant(any(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().tenantId()).isEqualTo(2001L);
        assertThat(updateCaptor.getValue().tenantName()).isEqualTo("HK Platform Updated");
        assertThat(updateCaptor.getValue().tenantType()).isEqualTo(IamTenantType.ORGANIZATION);
        assertThat(updateCaptor.getValue().status()).isEqualTo(IamTenantStatus.DISABLED);
        assertThat(updateCaptor.getValue().appIds()).containsExactly(10L, 11L);

        ArgumentCaptor<DeleteManagedTenantCommand> deleteCaptor =
                ArgumentCaptor.forClass(DeleteManagedTenantCommand.class);
        verify(tenantManagementService).deleteTenant(any(), deleteCaptor.capture());
        assertThat(deleteCaptor.getValue().tenantId()).isEqualTo(2001L);

        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(3))
                .authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsExactly("iam:tenant:create", "iam:tenant:update", "iam:tenant:delete");
    }

    @Test
    void rejectsNonAdminTenantWithStableErrorCode() throws Exception {
        when(tenantManagementService.listTenants(any()))
                .thenThrow(IamTenantManagementException.adminRequired());

        mockMvc.perform(get("/api/v1/iam/tenants")
                        .header("Authorization", "Bearer " + token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("IAM_TENANT_ADMIN_REQUIRED"));
    }

    @Test
    void platformTokenStillReachesCreateService() throws Exception {
        when(tenantManagementService.createTenant(any(), any())).thenReturn(sampleCreatedTenant());

        mockMvc.perform(post("/api/v1/iam/tenants")
                        .header("Authorization", "Bearer " + token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantCode": "platform-hk",
                                  "tenantName": "HK Platform",
                                  "tenantType": "PLATFORM",
                                  "appIds": []
                                }
                                """))
                .andExpect(status().isOk());

        verify(tenantManagementService).createTenant(any(), any());
    }

    @Test
    void rejectsCreateWithoutPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/iam/tenants")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantCode": "platform-hk",
                                  "tenantName": "HK Platform",
                                  "tenantType": "PLATFORM",
                                  "appIds": []
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verify(tenantManagementService, never()).createTenant(any(), any());
    }

    @Test
    void listsMembersAndCandidatesForAdminTenantWithStringIds() throws Exception {
        when(tenantManagementService.listTenantUsers(any(), any())).thenReturn(List.of(sampleMember()));
        when(tenantManagementService.searchTenantUserCandidates(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new IamManagedTenantUserCandidatePage(List.of(sampleCandidate()), 1));

        mockMvc.perform(get("/api/v1/iam/tenants/2001/users")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].userId").value("2002"))
                .andExpect(jsonPath("$.data[0].username").value("alice"))
                .andExpect(jsonPath("$.data[0].userType").value("INTERNAL"));

        mockMvc.perform(get("/api/v1/iam/tenants/2001/user-candidates")
                        .param("keyword", "bob")
                        .param("pageNo", "2")
                        .param("pageSize", "10")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("2003"))
                .andExpect(jsonPath("$.data.items[0].username").value("bob"))
                .andExpect(jsonPath("$.data.items[0].bound").value(false))
                .andExpect(jsonPath("$.data.total").value("1"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10));

        verify(tenantManagementService).listTenantUsers(any(), eq(2001L));
        verify(tenantManagementService).searchTenantUserCandidates(any(), eq(2001L), eq("bob"), eq(2), eq(10));
        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(2)).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsOnly("iam:tenant:read");
    }

    @Test
    void bindsAndUnbindsUsersWithBindPermission() throws Exception {
        mockMvc.perform(post("/api/v1/iam/tenants/2001/users")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userIds": ["2002"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(delete("/api/v1/iam/tenants/2001/users/2002")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<BindManagedTenantUsersCommand> bindCaptor =
                ArgumentCaptor.forClass(BindManagedTenantUsersCommand.class);
        verify(tenantManagementService).bindTenantUsers(any(), bindCaptor.capture());
        assertThat(bindCaptor.getValue().tenantId()).isEqualTo(2001L);
        assertThat(bindCaptor.getValue().userIds()).containsExactly(2002L);
        assertThat(bindCaptor.getValue().grantSuperAdmin()).isFalse();

        ArgumentCaptor<UnbindManagedTenantUserCommand> unbindCaptor =
                ArgumentCaptor.forClass(UnbindManagedTenantUserCommand.class);
        verify(tenantManagementService).unbindTenantUser(any(), unbindCaptor.capture());
        assertThat(unbindCaptor.getValue().tenantId()).isEqualTo(2001L);
        assertThat(unbindCaptor.getValue().userId()).isEqualTo(2002L);

        ArgumentCaptor<AuthorizationRequest> authorizationCaptor =
                ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort, times(2)).authorize(any(), authorizationCaptor.capture());
        assertThat(authorizationCaptor.getAllValues())
                .extracting(AuthorizationRequest::permissionCode)
                .containsExactly("iam:tenant:bind-user", "iam:tenant:bind-user");
    }

    @Test
    void bindsUsersAndGrantsSuperAdminWhenRequested() throws Exception {
        mockMvc.perform(post("/api/v1/iam/tenants/2001/users")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userIds": ["2002"],
                                  "grantSuperAdmin": true
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<BindManagedTenantUsersCommand> bindCaptor =
                ArgumentCaptor.forClass(BindManagedTenantUsersCommand.class);
        verify(tenantManagementService).bindTenantUsers(any(), bindCaptor.capture());
        assertThat(bindCaptor.getValue().userIds()).containsExactly(2002L);
        assertThat(bindCaptor.getValue().grantSuperAdmin()).isTrue();
    }

    @Test
    void rejectsBindWithoutPermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/iam/tenants/2001/users")
                        .header("Authorization", "Bearer " + token(adminTenantContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "userIds": ["2002"]
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verify(tenantManagementService, never()).bindTenantUsers(any(), any());
    }

    @Test
    void listsCandidatesWithoutKeyword() throws Exception {
        when(tenantManagementService.searchTenantUserCandidates(any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new IamManagedTenantUserCandidatePage(List.of(sampleCandidate()), 1));

        mockMvc.perform(get("/api/v1/iam/tenants/2001/user-candidates")
                        .header("Authorization", "Bearer " + token(adminTenantContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].userId").value("2003"))
                .andExpect(jsonPath("$.data.items[0].bound").value(false))
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20));

        verify(tenantManagementService).searchTenantUserCandidates(any(), eq(2001L), eq(null), eq(1), eq(20));
    }

    private String token() {
        return token(adminContext());
    }

    private static SecurityContext adminTenantContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "内置租户", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(new SecurityDataScope("test", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-admin",
                AuthenticationMethod.BEARER
        );
    }

    private static IamManagedTenantView sampleTenant() {
        return new IamManagedTenantView(
                1L,
                "admin",
                "内置租户",
                IamTenantType.ADMIN,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                true,
                List.of(new IamManagedTenantAppView(10L, "platform", "Platform Console", "ACTIVE")),
                Instant.parse("2026-08-21T00:00:00Z"),
                Instant.parse("2026-08-21T01:00:00Z")
        );
    }

    private static IamManagedTenantUserView sampleMember() {
        return new IamManagedTenantUserView(
                2002L,
                "alice",
                "Alice",
                IamUserType.INTERNAL,
                Instant.parse("2026-08-21T00:00:00Z")
        );
    }

    private static IamManagedTenantUserCandidateView sampleCandidate() {
        return new IamManagedTenantUserCandidateView(2003L, "bob", "Bob", IamUserType.INTERNAL, false, null);
    }

    private static IamManagedTenantView sampleCreatedTenant() {
        return new IamManagedTenantView(
                2001L,
                "platform-hk",
                "HK Platform",
                IamTenantType.PLATFORM,
                IamTenantStatus.ACTIVE,
                IamTenantIsolationMode.SHARED_SCHEMA,
                false,
                List.of(new IamManagedTenantAppView(10L, "platform", "Platform Console", "ACTIVE")),
                Instant.parse("2026-08-21T00:00:00Z"),
                Instant.parse("2026-08-21T01:00:00Z")
        );
    }
}
