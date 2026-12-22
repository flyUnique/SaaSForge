package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record IamManagedTenantUserCandidatePage(
        List<IamManagedTenantUserCandidateView> items,
        long total
) {
    public IamManagedTenantUserCandidatePage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
