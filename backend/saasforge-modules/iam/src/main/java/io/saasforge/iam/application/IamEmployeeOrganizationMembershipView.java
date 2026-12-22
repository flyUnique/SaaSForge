package io.saasforge.iam.application;

import java.util.Objects;

public record IamEmployeeOrganizationMembershipView(
        Long orgId,
        String orgName,
        Long positionId,
        String positionName,
        boolean primaryMember,
        boolean leader
) {

    public IamEmployeeOrganizationMembershipView {
        Objects.requireNonNull(orgId, "orgId must not be null");
        if (orgName == null || orgName.isBlank()) {
            throw new IllegalArgumentException("orgName must not be blank");
        }
    }
}
