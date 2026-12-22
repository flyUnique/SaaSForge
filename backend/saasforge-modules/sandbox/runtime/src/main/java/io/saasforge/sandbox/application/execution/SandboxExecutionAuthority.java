package io.saasforge.sandbox.application.execution;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public sealed interface SandboxExecutionAuthority
        permits SandboxExecutionAuthority.User, SandboxExecutionAuthority.System {

    record User(SecurityContext context) implements SandboxExecutionAuthority {

        public User {
            Objects.requireNonNull(context, "context must not be null");
        }
    }

    record System(
            SandboxRuntimeScope scope,
            String actorType,
            Long actorId,
            String executionReference
    ) implements SandboxExecutionAuthority {

        public System {
            Objects.requireNonNull(scope, "scope must not be null");
            actorType = nonBlank(actorType, "actorType");
            if (actorId != null && actorId <= 0) {
                throw new IllegalArgumentException("actorId must be positive when present");
            }
            executionReference = nonBlank(executionReference, "executionReference");
        }
    }

    private static String nonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
