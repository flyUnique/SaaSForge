package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class IamTenantManagementException extends ApplicationException {

    private IamTenantManagementException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public static IamTenantManagementException adminRequired() {
        return new IamTenantManagementException(
                ErrorType.FORBIDDEN,
                "IAM_TENANT_ADMIN_REQUIRED",
                "admin tenant is required"
        );
    }

    public static IamTenantManagementException notFound(Long tenantId) {
        return new IamTenantManagementException(
                ErrorType.NOT_FOUND,
                "IAM_TENANT_NOT_FOUND",
                "tenant not found: " + tenantId
        );
    }

    public static IamTenantManagementException duplicateCode(String tenantCode) {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_TENANT_CODE_DUPLICATE",
                "tenant code already exists: " + tenantCode
        );
    }

    public static IamTenantManagementException invalidType() {
        return new IamTenantManagementException(
                ErrorType.BAD_REQUEST,
                "IAM_TENANT_TYPE_INVALID",
                "tenant type is invalid"
        );
    }

    public static IamTenantManagementException builtinProtected() {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_BUILTIN_TENANT_PROTECTED",
                "builtin tenant is protected"
        );
    }

    public static IamTenantManagementException currentTenantProtected() {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_CURRENT_TENANT_PROTECTED",
                "current tenant is protected"
        );
    }

    public static IamTenantManagementException inUse(Long tenantId) {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_TENANT_IN_USE",
                "tenant is still in use: " + tenantId
        );
    }

    public static IamTenantManagementException appNotFound(Long appId) {
        return new IamTenantManagementException(
                ErrorType.NOT_FOUND,
                "IAM_APP_NOT_FOUND",
                "app not found: " + appId
        );
    }

    public static IamTenantManagementException currentAppUnbind() {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_TENANT_CURRENT_APP_UNBIND",
                "cannot unbind current app from current tenant"
        );
    }

    public static IamTenantManagementException userNotFound() {
        return new IamTenantManagementException(
                ErrorType.NOT_FOUND,
                "IAM_USER_NOT_FOUND",
                "user not found"
        );
    }

    public static IamTenantManagementException alreadyBound(Long userId) {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_TENANT_USER_ALREADY_BOUND",
                "user already bound: " + userId
        );
    }

    public static IamTenantManagementException notBound(Long userId) {
        return new IamTenantManagementException(
                ErrorType.NOT_FOUND,
                "IAM_TENANT_USER_NOT_BOUND",
                "user not bound: " + userId
        );
    }

    public static IamTenantManagementException selfUnbind() {
        return new IamTenantManagementException(
                ErrorType.CONFLICT,
                "IAM_TENANT_USER_SELF_UNBIND",
                "cannot unbind current session user from current tenant"
        );
    }

    public static IamTenantManagementException keywordRequired() {
        return new IamTenantManagementException(
                ErrorType.BAD_REQUEST,
                "IAM_TENANT_USER_KEYWORD_REQUIRED",
                "keyword is required"
        );
    }
}
