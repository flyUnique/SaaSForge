package io.saasforge.iam.application;

public record LoginCommand(
        String account,
        String password
) {
    public LoginCommand {
        if (account == null || account.isBlank()) {
            throw new IllegalArgumentException("account must not be blank");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("password must not be blank");
        }
    }
}
