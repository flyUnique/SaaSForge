package io.saasforge.agent.application.security;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Caller admission for user-driven Agent operations, independent of telemetry persistence. */
public final class AgentCallerContexts {
    private AgentCallerContexts() {}

    public static void requireRegisteredCallerType(PrincipalType type) {
        Objects.requireNonNull(type, "principalType must not be null");
        if (type == PrincipalType.ANONYMOUS || type == PrincipalType.SYSTEM) {
            throw new IllegalArgumentException("AGENT_CALLER_ACTOR_INVALID");
        }
    }

    public static void requireDirectoryOperator(SecurityContext context) {
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || !"ADMIN".equals(context.tenantContext().tenantType())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "agent directory management access denied");
        }
        requireAuthenticated(context);
    }

    public static void requireAuthenticated(SecurityContext context) {
        SecurityContext required = Objects.requireNonNull(context, "context must not be null");
        requireRegisteredCallerType(required.actor().actorType());
        AgentContracts.requirePositiveId(required.actor().actorId(), "actorId");
        AgentContracts.requirePositiveId(required.sessionId(), "sessionId");
        Objects.requireNonNull(required.authMethod(), "authenticationMethod must not be null");
    }
}
