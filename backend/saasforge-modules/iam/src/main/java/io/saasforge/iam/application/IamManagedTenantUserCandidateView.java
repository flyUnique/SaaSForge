package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserType;

import java.time.Instant;
import java.util.Objects;

public record IamManagedTenantUserCandidateView(
        Long userId,
        String username,
        String displayName,
        IamUserType userType,
        boolean bound,
        Instant boundAt
) {
    public IamManagedTenantUserCandidateView {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(username, "username must not be null");
        Objects.requireNonNull(displayName, "displayName must not be null");
        Objects.requireNonNull(userType, "userType must not be null");
    }
}
