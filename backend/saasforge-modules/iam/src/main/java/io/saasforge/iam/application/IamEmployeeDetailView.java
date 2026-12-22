package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamRole;

import java.util.List;
import java.util.Objects;

public record IamEmployeeDetailView(
        IamEmployeeOrganizationView employee,
        List<IamRole> roles
) {
    public IamEmployeeDetailView {
        Objects.requireNonNull(employee, "employee must not be null");
        roles = List.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
    }
}
