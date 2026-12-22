package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class IamTenantAppInitializationException extends ApplicationException {

    public static final String CURRENT_TENANT_APP_NOT_ALLOWED_CODE =
            "IAM_TENANT_APP_INIT_CURRENT_TENANT_APP_NOT_ALLOWED";

    private IamTenantAppInitializationException(String code, String message, ErrorType type) {
        super(type, code, message);
    }

    public static IamTenantAppInitializationException templateNotFound(Long templateId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_TEMPLATE_NOT_FOUND",
                "tenant app initialization template not found: " + templateId,
                ErrorType.NOT_FOUND
        );
    }

    public static IamTenantAppInitializationException activeTemplateNotFound(Long appId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_ACTIVE_TEMPLATE_NOT_FOUND",
                "active tenant app initialization template not found: " + appId,
                ErrorType.NOT_FOUND
        );
    }

    public static IamTenantAppInitializationException templateVersionNotFound(Long templateId, Long versionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_TEMPLATE_VERSION_NOT_FOUND",
                "tenant app initialization template version not found: templateId=" + templateId
                        + ", versionId=" + versionId,
                ErrorType.NOT_FOUND
        );
    }

    public static IamTenantAppInitializationException templateVersionNotPublished(Long versionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_TEMPLATE_VERSION_NOT_PUBLISHED",
                "tenant app initialization template version is not published: " + versionId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException activeTemplateVersionDeleteForbidden(Long versionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_ACTIVE_VERSION_DELETE_FORBIDDEN",
                "active tenant app initialization template version cannot be deleted: " + versionId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException templateVersionInUse(Long versionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_VERSION_IN_USE",
                "tenant app initialization template version is referenced by initialization execution: " + versionId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException publishedTemplateVersionDeleteForbidden(Long versionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_PUBLISHED_VERSION_DELETE_FORBIDDEN",
                "published tenant app initialization template history cannot be deleted: " + versionId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException tenantAppNotActive(Long tenantId, Long appId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_TENANT_APP_NOT_ACTIVE",
                "tenant app is not active for initialization: tenantId=" + tenantId + ", appId=" + appId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException currentTenantAppNotAllowed(Long tenantId, Long appId) {
        return new IamTenantAppInitializationException(
                CURRENT_TENANT_APP_NOT_ALLOWED_CODE,
                "current tenant current app cannot be initialized: tenantId=" + tenantId + ", appId=" + appId,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException executionNotFound(Long executionId) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_EXECUTION_NOT_FOUND",
                "tenant app initialization execution not found: " + executionId,
                ErrorType.NOT_FOUND
        );
    }

    public static IamTenantAppInitializationException permissionNotFound(String permissionCode) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_PERMISSION_NOT_FOUND",
                "tenant app initialization permission not found: " + permissionCode,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException roleConflict(Long versionId, String code, String detail) {
        return new IamTenantAppInitializationException("IAM_TENANT_APP_INIT_ROLE_CONFLICT",
                "initialization conflict for template version " + versionId + ", role " + code + ": " + detail,
                ErrorType.CONFLICT);
    }

    public static IamTenantAppInitializationException roleNotFound(String roleCode) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_ROLE_NOT_FOUND",
                "tenant app initialization role not found: " + roleCode,
                ErrorType.CONFLICT
        );
    }

    public static IamTenantAppInitializationException dataScopeNotFound(String resourceCode) {
        return new IamTenantAppInitializationException(
                "IAM_TENANT_APP_INIT_DATA_SCOPE_NOT_FOUND",
                "tenant app initialization data scope not found: " + resourceCode,
                ErrorType.CONFLICT
        );
    }
}
