package io.saasforge.iam.core.access;

import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/** Immutable provenance shared by all grant and revoke actions in one operation. */
public record IamScopeChangeSource(
        Long tenantId,
        Long sourceAppId,
        Origin origin,
        PrincipalType actorType,
        Long actorId,
        Long initializationExecutionId,
        String traceId,
        Instant actedAt
) {
    public enum Origin { ROLE_MAINTENANCE, ROLE_DELETION, TENANT_DELETION, INITIALIZATION }
    public enum Action { GRANTED, REVOKED }

    public IamScopeChangeSource {
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(sourceAppId);
        Objects.requireNonNull(origin);
        Objects.requireNonNull(actedAt);
        if (origin == Origin.INITIALIZATION) {
            if (actorType != PrincipalType.SYSTEM || actorId != null
                    || initializationExecutionId == null || initializationExecutionId <= 0) {
                throw new IllegalArgumentException("initialization must identify its SYSTEM execution");
            }
        } else if (actorType != PrincipalType.SYS_USER || actorId == null || actorId <= 0
                || initializationExecutionId != null) {
            throw new IllegalArgumentException("role scope changes require a user actor");
        }
    }

    public static IamScopeChangeSource user(SecurityContext context, Long tenantId, Origin origin, Instant now) {
        if (context.authMethod() != AuthenticationMethod.BEARER
                || origin != Origin.TENANT_DELETION && !context.isCurrentTenant(tenantId)) {
            throw new IllegalArgumentException("role scope change context mismatch");
        }
        return new IamScopeChangeSource(tenantId, context.appId(), origin, context.actor().actorType(),
                context.actor().actorId(), null, context.traceId(), now);
    }

    public static IamScopeChangeSource initialization(IamTenantAppInitializationExecution execution, Instant now) {
        return new IamScopeChangeSource(execution.tenantId(), execution.appId(), Origin.INITIALIZATION,
                PrincipalType.SYSTEM, null, execution.executionId(), null, now);
    }
}
