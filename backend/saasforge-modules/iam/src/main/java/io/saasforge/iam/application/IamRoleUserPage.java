package io.saasforge.iam.application;

import java.util.List;
import java.util.Objects;

public record IamRoleUserPage(
        List<IamRoleUserView> items,
        long total
) {
    public IamRoleUserPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
