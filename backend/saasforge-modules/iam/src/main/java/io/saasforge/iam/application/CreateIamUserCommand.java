package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateIamUserCommand(
        SecurityContext context,
        IamUserType userType,
        String username,
        String mobile,
        String email,
        String password,
        String displayName
) {
    public CreateIamUserCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(userType, "userType must not be null");
        username = trimToNull(username);
        mobile = trimToNull(mobile);
        email = trimToNull(email);
        if (username == null && mobile == null && email == null) {
            throw new IllegalArgumentException("at least one account identifier is required");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("password must not be blank");
        }
        displayName = trimToNull(displayName);
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
