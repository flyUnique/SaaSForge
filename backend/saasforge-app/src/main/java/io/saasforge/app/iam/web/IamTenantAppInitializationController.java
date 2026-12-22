package io.saasforge.app.iam.web;

import io.saasforge.app.iam.config.IamTenantAppInitializationAsyncSubmitter;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.iam.application.IamAccessManagementService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.access.IamPermission;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.core.initialization.CreateTenantAppInitializationTemplateCommand;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationDataScopeDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDataScopeGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRoleDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRolePermissionGrantDefinition;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.iam.core.initialization.PublishTenantAppInitializationVersionCommand;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/iam/tenant-app-initialization")
@RequirePrincipal(PrincipalType.SYS_USER)
public class IamTenantAppInitializationController {

    private static final String RESOURCE_CODE = "iam:tenant-initialization";

    private final ObjectProvider<IamTenantAppInitializationService> initializationServiceProvider;
    private final ObjectProvider<IamAccessManagementService> accessManagementServiceProvider;
    private final ObjectProvider<IamTenantAppInitializationAsyncSubmitter> asyncSubmitterProvider;

    public IamTenantAppInitializationController(
            ObjectProvider<IamTenantAppInitializationService> initializationServiceProvider,
            ObjectProvider<IamAccessManagementService> accessManagementServiceProvider,
            ObjectProvider<IamTenantAppInitializationAsyncSubmitter> asyncSubmitterProvider
    ) {
        this.initializationServiceProvider = Objects.requireNonNull(
                initializationServiceProvider,
                "initializationServiceProvider must not be null"
        );
        this.accessManagementServiceProvider = Objects.requireNonNull(
                accessManagementServiceProvider,
                "accessManagementServiceProvider must not be null"
        );
        this.asyncSubmitterProvider = Objects.requireNonNull(
                asyncSubmitterProvider,
                "asyncSubmitterProvider must not be null"
        );
    }

    @GetMapping("/templates")
    @RequirePermission(permissionCode = "iam:tenant-initialization:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<IamTenantAppInitializationTemplate>> listTemplates(@RequestParam Long appId) {
        return WebResponse.success(initializationService().listTemplates(SecurityContextHolder.requireContext(), appId));
    }

    @PostMapping("/templates")
    @RequirePermission(permissionCode = "iam:tenant-initialization:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<IamTenantAppInitializationTemplate> createTemplate(
            @RequestBody CreateTemplateRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(initializationService().createTemplate(new CreateTenantAppInitializationTemplateCommand(
                context,
                request.appId(),
                request.templateCode(),
                request.templateName(),
                request.description()
        )));
    }

    @GetMapping("/templates/{templateId}/versions")
    @RequirePermission(permissionCode = "iam:tenant-initialization:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<IamTenantAppInitializationTemplateVersion>> listTemplateVersions(
            @PathVariable Long templateId
    ) {
        return WebResponse.success(initializationService().listTemplateVersions(SecurityContextHolder.requireContext(), templateId));
    }

    @PostMapping("/templates/{templateId}/versions")
    @RequirePermission(permissionCode = "iam:tenant-initialization:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<IamTenantAppInitializationTemplateVersion> publishTemplateVersion(
            @PathVariable Long templateId,
            @RequestBody PublishTemplateVersionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(initializationService().publishTemplateVersion(
                new PublishTenantAppInitializationVersionCommand(
                        context,
                        templateId,
                        request.description(),
                        request.roles(),
                        request.dataScopes(),
                        request.rolePermissionGrants(),
                        request.roleDataScopeGrants()
                )
        ));
    }

    @PostMapping("/templates/{templateId}/versions/{versionId}/activate")
    @RequirePermission(permissionCode = "iam:tenant-initialization:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<IamTenantAppInitializationTemplateVersion> activateTemplateVersion(
            @PathVariable Long templateId,
            @PathVariable Long versionId
    ) {
        return WebResponse.success(initializationService().activateTemplateVersion(
                SecurityContextHolder.requireContext(),
                templateId,
                versionId
        ));
    }

    @DeleteMapping("/templates/{templateId}/versions/{versionId}")
    @RequirePermission(permissionCode = "iam:tenant-initialization:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> deleteTemplateVersion(
            @PathVariable Long templateId,
            @PathVariable Long versionId
    ) {
        initializationService().deleteTemplateVersion(SecurityContextHolder.requireContext(), templateId, versionId);
        return WebResponse.success(null);
    }

    @GetMapping("/permissions")
    @RequirePermission(permissionCode = "iam:tenant-initialization:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<IamPermission>> listPermissions(
            @RequestParam Long appId,
            @RequestParam(required = false) IamPermissionType permissionType
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        io.saasforge.iam.application.IamInitializationTargetAccess.require(context, appId, "read");
        return WebResponse.success(accessManagementService().listPermissions(context.tenantId(), appId, permissionType));
    }

    @PostMapping("/executions")
    @RequirePermission(permissionCode = "iam:tenant-initialization:run", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<IamTenantAppInitializationExecution> submitExecution(
            @RequestBody SubmitExecutionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        IamTenantAppInitializationAsyncSubmitter submitter = FeatureAvailability.require(
                asyncSubmitterProvider,
                "IAM_TENANT_APP_INIT_ASYNC_UNAVAILABLE",
                "tenant app initialization async submitter unavailable"
        );
        return WebResponse.success(submitter.submit(
                context,
                request.tenantId(),
                request.appId(),
                "MANUAL"
        ));
    }

    @GetMapping("/executions/{executionId}")
    @RequirePermission(permissionCode = "iam:tenant-initialization:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<IamTenantAppInitializationExecution> findExecution(@PathVariable Long executionId) {
        return WebResponse.success(initializationService().findExecution(executionId));
    }

    private IamTenantAppInitializationService initializationService() {
        return FeatureAvailability.require(
                initializationServiceProvider,
                "IAM_TENANT_APP_INIT_FEATURE_UNAVAILABLE",
                "tenant app initialization feature is not configured"
        );
    }

    private IamAccessManagementService accessManagementService() {
        return FeatureAvailability.require(
                accessManagementServiceProvider,
                "IAM_ACCESS_FEATURE_UNAVAILABLE",
                "IAM access feature is not configured"
        );
    }

    public record CreateTemplateRequest(
            Long appId,
            String templateCode,
            String templateName,
            String description
    ) {
    }

    public record PublishTemplateVersionRequest(
            String description,
            List<IamTenantAppInitializationRoleDefinition> roles,
            List<IamTenantAppInitializationDataScopeDefinition> dataScopes,
            List<IamTenantAppInitializationRolePermissionGrantDefinition> rolePermissionGrants,
            List<IamTenantAppInitializationRoleDataScopeGrantDefinition> roleDataScopeGrants
    ) {
        public PublishTemplateVersionRequest {
            roles = List.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
            dataScopes = List.copyOf(Objects.requireNonNull(dataScopes, "dataScopes must not be null"));
            rolePermissionGrants = List.copyOf(Objects.requireNonNull(
                    rolePermissionGrants,
                    "rolePermissionGrants must not be null"
            ));
            roleDataScopeGrants = List.copyOf(Objects.requireNonNull(
                    roleDataScopeGrants,
                    "roleDataScopeGrants must not be null"
            ));
        }
    }

    public record SubmitExecutionRequest(
            Long tenantId,
            Long appId
    ) {
    }
}
