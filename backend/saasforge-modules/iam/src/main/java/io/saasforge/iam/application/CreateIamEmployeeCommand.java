package io.saasforge.iam.application;

import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record CreateIamEmployeeCommand(
        SecurityContext context,
        Long orgId,
        Long positionId,
        String username,
        String mobile,
        String email,
        String password,
        String displayName
) {

    public CreateIamEmployeeCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(orgId, "orgId must not be null");
    }

    public CreateIamUserCommand toCreateUserCommand() {
        return new CreateIamUserCommand(
                context,
                IamUserType.INTERNAL,
                username,
                mobile,
                email,
                password,
                displayName
        );
    }
}
