package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;

import java.util.Objects;

public record IamRoleUserView(
        Long userId,
        String username,
        String displayName,
        IamUserType userType,
        IamUserStatus status,
        String primaryOrganizationName
) {
    public IamRoleUserView {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(userType, "userType must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
