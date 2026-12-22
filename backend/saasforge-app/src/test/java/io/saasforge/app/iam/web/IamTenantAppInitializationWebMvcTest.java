package io.saasforge.app.iam.web;


import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.access.IamApiKeyPermissionRiskLevel;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = IamTenantAppInitializationController.class,
        properties = {
                "saasforge.auth.token-secret=iam-tenant-init-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class IamTenantAppInitializationWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private IamAccessManagementService accessManagementService;

    @MockitoBean
    private IamTenantAppInitializationService initializationService;

    @Test
    void listsPermissionCandidatesThroughRegisteredController() throws Exception {
        when(accessManagementService.listPermissions(1L, 1L, IamPermissionType.API))
                .thenReturn(List.of(globalApiPermission()));

        mockMvc.perform(get("/api/v1/iam/tenant-app-initialization/permissions")
                        .param("appId", "1")
                        .param("permissionType", "API")
                        .header("Authorization", bearer(initializationContext("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].permissionCode").value("iam:tenant-initialization:read"))
                .andExpect(jsonPath("$.data[0].metadataScope").value("GLOBAL"));

        verify(accessManagementService).listPermissions(1L, 1L, IamPermissionType.API);
    }

    @Test
    void rejectsPlatformTenantBeforeQueryingPermissionCandidates() throws Exception {
        mockMvc.perform(get("/api/v1/iam/tenant-app-initialization/permissions")
                        .param("appId", "1")
                        .param("permissionType", "API")
                        .header("Authorization", bearer(initializationContext("PLATFORM"))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(accessManagementService);
    }

    @Test
    void publishesTemplateVersionFromSelectedExistingIamElements() throws Exception {
        when(initializationService.publishTemplateVersion(any())).thenReturn(templateVersion());

        mockMvc.perform(post("/api/v1/iam/tenant-app-initialization/templates/500/versions")
                        .header("Authorization", bearer(initializationContext("ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "description": "外部成员默认权限、角色和数据范围",
                                  "roles": [
                                    {
                                      "roleCode": "EXTERNAL",
                                      "roleName": "外部成员用户",
                                      "userType": "EXTERNAL",
                                      "description": "内置外部成员用户角色，供外部成员绑定账号使用"
                                    }
                                  ],
                                  "dataScopes": [
                                    {
                                      "resourceCode": "record:workbench",
                                      "scopeType": "ASSIGNED",
                                      "description": "外部成员工作台自有数据"
                                    }
                                  ],
                                  "rolePermissionGrants": [
                                    {
                                      "roleCode": "EXTERNAL",
                                      "permissionCode": "record:workbench:read"
                                    }
                                  ],
                                  "roleDataScopeGrants": [
                                    {
                                      "roleCode": "EXTERNAL",
                                      "resourceCode": "record:workbench",
                                      "scopeType": "ASSIGNED"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("600"))
                .andExpect(jsonPath("$.data.roles[0].roleCode").value("EXTERNAL"));

        org.mockito.ArgumentCaptor<PublishTenantAppInitializationVersionCommand> captor =
                org.mockito.ArgumentCaptor.forClass(PublishTenantAppInitializationVersionCommand.class);
        verify(initializationService).publishTemplateVersion(captor.capture());
        assertThat(captor.getValue().templateId()).isEqualTo(500L);
        assertThat(captor.getValue().roles()).hasSize(1);
        assertThat(captor.getValue().dataScopes()).hasSize(1);
        assertThat(captor.getValue().rolePermissionGrants()).hasSize(1);
        assertThat(captor.getValue().roleDataScopeGrants()).hasSize(1);
    }

    @Test
    void activatesTemplateVersionThroughRegisteredController() throws Exception {
        when(initializationService.activateTemplateVersion(any(), eq(500L), eq(600L)))
                .thenReturn(templateVersion());

        mockMvc.perform(post("/api/v1/iam/tenant-app-initialization/templates/500/versions/600/activate")
                        .header("Authorization", bearer(initializationContext("ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.versionId").value("600"))
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"));

        verify(initializationService).activateTemplateVersion(any(), eq(500L), eq(600L));
    }

    @Test
    void deletesTemplateVersionThroughRegisteredController() throws Exception {
        mockMvc.perform(delete("/api/v1/iam/tenant-app-initialization/templates/500/versions/600")
                        .header("Authorization", bearer(initializationContext("ADMIN"))))
                .andExpect(status().isOk());

        verify(initializationService).deleteTemplateVersion(any(), eq(500L), eq(600L));
    }

    private static SecurityContext initializationContext(String tenantType) {
        SecurityContext base = adminContext();
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", tenantType, "Tenant 1", 1L),
                base.appContext(), base.tenantIds(), base.actor(), base.roleCodes(), base.permissionCodes(),
                base.dataScopes(), base.primaryOrgId(), base.orgIds(), base.positionIds(), base.traceId(),
                base.authMethod(), base.sessionId(), base.executionReference());
    }

    private static IamPermission globalApiPermission() {
        Instant now = Instant.parse("2026-08-27T00:00:00Z");
        return new IamPermission(
                null,
                null,
                MetadataScope.GLOBAL,
                1001L,
                "iam:tenant-initialization:read",
                "租户初始化读取",
                IamPermissionType.API,
                "iam:tenant-initialization",
                "read",
                IamPermissionStatus.ACTIVE,
                false,
                IamApiKeyPermissionRiskLevel.FORBIDDEN,
                "Read tenant app initialization configuration",
                now,
                now
        , MetadataMaintenanceActor.system("fixture:IamTenantAppInitializationWebMvcTest"), MetadataMaintenanceActor.system("fixture:IamTenantAppInitializationWebMvcTest"), 0L);
    }

    private static IamTenantAppInitializationTemplateVersion templateVersion() {
        Instant now = Instant.parse("2026-08-27T00:00:00Z");
        return new IamTenantAppInitializationTemplateVersion(
                600L,
                500L,
                1L,
                1L,
                IamTenantAppInitializationVersionStatus.PUBLISHED,
                "外部成员默认权限、角色和数据范围",
                List.of(new IamTenantAppInitializationRoleDefinition(
                        "EXTERNAL",
                        "外部成员用户",
                        "EXTERNAL",
                        "内置外部成员用户角色，供外部成员绑定账号使用"
                )),
                List.of(new IamTenantAppInitializationDataScopeDefinition(
                        "record:workbench",
                        DataScopeType.ASSIGNED,
                        null,
                        null,
                        "外部成员工作台自有数据"
                )),
                List.of(new IamTenantAppInitializationRolePermissionGrantDefinition(
                        "EXTERNAL",
                        "record:workbench:read"
                )),
                List.of(new IamTenantAppInitializationRoleDataScopeGrantDefinition(
                        "EXTERNAL",
                        "record:workbench",
                        DataScopeType.ASSIGNED,
                        null,
                        null
                )),
                PrincipalType.SYS_USER,
                1001L,
                now,
                now
        );
    }
}
