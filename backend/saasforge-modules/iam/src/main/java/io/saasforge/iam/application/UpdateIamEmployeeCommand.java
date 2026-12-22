package io.saasforge.iam.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record UpdateIamEmployeeCommand(
        SecurityContext context,
        Long userId,
        String mobile,
        String email,
        String displayName
) {

    public UpdateIamEmployeeCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        mobile = trimToNull(mobile);
        email = trimToNull(email);
        displayName = displayName.trim();
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
