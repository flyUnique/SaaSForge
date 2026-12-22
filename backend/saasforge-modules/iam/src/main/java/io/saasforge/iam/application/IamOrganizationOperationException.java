package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class IamOrganizationOperationException extends ApplicationException {

    private IamOrganizationOperationException(String errorCode, String message) {
        super(ErrorType.BAD_REQUEST, errorCode, message);
    }

    public static IamOrganizationOperationException orgNotFound(Long orgId) {
        return new IamOrganizationOperationException("IAM_ORG_NOT_FOUND", "organization not found: " + orgId);
    }

    public static IamOrganizationOperationException invalidTarget(Long targetOrgId) {
        return new IamOrganizationOperationException("IAM_ORG_TARGET_INVALID", "invalid target organization: " + targetOrgId);
    }

    public static IamOrganizationOperationException rootDeletionForbidden(Long orgId) {
        return new IamOrganizationOperationException(
                "IAM_ORG_ROOT_DELETE_FORBIDDEN",
                "root organization cannot be deleted: " + orgId
        );
    }

    public static IamOrganizationOperationException orgMemberNotFound(Long userId, Long orgId) {
        return new IamOrganizationOperationException(
                "IAM_ORG_MEMBER_NOT_FOUND",
                "active organization member not found: userId=" + userId + ", orgId=" + orgId
        );
    }

    public static IamOrganizationOperationException unsupportedUserType(Long userId) {
        return new IamOrganizationOperationException(
                "IAM_ORG_MEMBER_USER_TYPE_UNSUPPORTED",
                "organization member must be an internal employee: userId=" + userId
        );
    }

    public static IamOrganizationOperationException lastOrgMemberRemovalForbidden(Long userId) {
        return new IamOrganizationOperationException(
                "IAM_ORG_MEMBER_LAST_REMOVAL_FORBIDDEN",
                "cannot remove the only active organization member: userId=" + userId
        );
    }

    public static IamOrganizationOperationException invalidPosition(Long positionId) {
        return new IamOrganizationOperationException("IAM_ORG_POSITION_INVALID", "invalid position: " + positionId);
    }
}
