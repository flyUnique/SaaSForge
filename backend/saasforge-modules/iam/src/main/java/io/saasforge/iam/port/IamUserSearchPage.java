package io.saasforge.iam.port;

import io.saasforge.iam.core.user.IamUser;

import java.util.List;
import java.util.Objects;

public record IamUserSearchPage(
        List<IamUser> items,
        long total
) {
    public IamUserSearchPage {
        items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative");
        }
    }
}
