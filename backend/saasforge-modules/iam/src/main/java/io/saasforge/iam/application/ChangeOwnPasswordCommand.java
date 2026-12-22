package io.saasforge.iam.application;

import java.util.Objects;

public record ChangeOwnPasswordCommand(
        Long userId,
        String currentPassword,
        String newPassword
) {
    public ChangeOwnPasswordCommand {
        Objects.requireNonNull(userId, "userId must not be null");
        if (currentPassword == null || currentPassword.isBlank()) {
            throw new IllegalArgumentException("currentPassword must not be blank");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("newPassword must not be blank");
        }
    }
}
