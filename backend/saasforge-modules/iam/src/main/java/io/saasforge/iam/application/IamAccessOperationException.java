package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class IamAccessOperationException extends ApplicationException {

    private IamAccessOperationException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public static IamAccessOperationException employeeNotFound(Long userId) {
        return new IamAccessOperationException(
                ErrorType.NOT_FOUND,
                "IAM_EMPLOYEE_NOT_FOUND",
                "employee not found: " + userId
        );
    }

    public static IamAccessOperationException roleNotFound(Long roleId) {
        return new IamAccessOperationException(ErrorType.NOT_FOUND, "IAM_ROLE_NOT_FOUND", "role not found: " + roleId);
    }

    public static IamAccessOperationException roleUserTypeMismatch(Long roleId, Long userId) {
        return new IamAccessOperationException(
                ErrorType.BAD_REQUEST,
                "IAM_ROLE_USER_TYPE_MISMATCH",
                "role and user types do not match: roleId=" + roleId + ", userId=" + userId
        );
    }

    public static IamAccessOperationException lastSuperAdminRequired() {
        return new IamAccessOperationException(
                ErrorType.CONFLICT,
                "IAM_LAST_SUPER_ADMIN_REQUIRED",
                "at least one active super administrator is required"
        );
    }

    public static IamAccessOperationException roleInUse(Long roleId) {
        return new IamAccessOperationException(
                ErrorType.CONFLICT,
                "IAM_ROLE_IN_USE",
                "role still has assigned users: " + roleId
        );
    }

    public static IamAccessOperationException superAdminDeletionForbidden(Long userId) {
        return new IamAccessOperationException(
                ErrorType.CONFLICT,
                "IAM_SUPER_ADMIN_DELETE_FORBIDDEN",
                "super administrator cannot be deleted: " + userId
        );
    }

    public static IamAccessOperationException dataScopeNotFound(Long dataScopeId) {
        return new IamAccessOperationException(
                ErrorType.NOT_FOUND,
                "IAM_DATA_SCOPE_NOT_FOUND",
                "data scope not found: " + dataScopeId
        );
    }

    public static IamAccessOperationException rolePermissionsChanged() {
        return new IamAccessOperationException(
                ErrorType.CONFLICT,
                "IAM_ROLE_PERMISSIONS_CHANGED",
                "role permissions or menu catalog changed, review the current assignments before saving"
        );
    }

    public static IamAccessOperationException roleDataScopesChanged() {
        return new IamAccessOperationException(
                ErrorType.CONFLICT,
                "IAM_ROLE_DATA_SCOPES_CHANGED",
                "role data scopes changed, review the current assignments before saving"
        );
    }

    public static IamAccessOperationException dataScopeResourceConflict(String resourceCode) {
        return new IamAccessOperationException(
                ErrorType.BAD_REQUEST,
                "IAM_DATA_SCOPE_RESOURCE_CONFLICT",
                "multiple data scopes selected for resource: " + resourceCode
        );
    }
}
