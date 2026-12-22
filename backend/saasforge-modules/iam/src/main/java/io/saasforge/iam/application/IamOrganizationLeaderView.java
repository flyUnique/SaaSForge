package io.saasforge.iam.application;

import java.util.Objects;

public record IamOrganizationLeaderView(
        Long userId,
        String displayName,
        String username
) {

    public IamOrganizationLeaderView {
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
