package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserStatus;

import java.util.List;
import java.util.Objects;

public record IamEmployeeOrganizationView(
        Long userId,
        String username,
        String mobile,
        String email,
        String displayName,
        IamUserStatus status,
        List<IamEmployeeOrganizationMembershipView> organizationMemberships,
        IamEmployeeOrganizationMembershipView primaryOrganization
) {

    public IamEmployeeOrganizationView {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        organizationMemberships = List.copyOf(
                Objects.requireNonNull(organizationMemberships, "organizationMemberships must not be null")
        );
    }
}
