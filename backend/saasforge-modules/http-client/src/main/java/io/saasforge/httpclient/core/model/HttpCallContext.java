package io.saasforge.httpclient.core.model;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

/** Trusted execution context. No HTTP API accepts this record as client input. */
public record HttpCallContext(SecurityContext securityContext, String executionReference) {
    public HttpCallContext {
        if (securityContext == null || executionReference == null || executionReference.isBlank()
                || executionReference.length() > 200 || executionReference.chars().anyMatch(Character::isISOControl)
                || securityContext.authMethod() == AuthenticationMethod.SYSTEM_EXECUTION
                    && !executionReference.equals(securityContext.executionReference())
                || securityContext.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                    && (securityContext.authMethod() != AuthenticationMethod.BEARER
                        || securityContext.actor().actorType() != PrincipalType.SYS_USER || securityContext.sessionId() == null)) {
            throw new IllegalArgumentException("HTTP_CONTEXT_REQUIRED");
        }
    }

    public Long appId() { return securityContext.appId(); }
    public Long tenantId() { return securityContext.tenantId(); }
    @Override public String toString() { return "HttpCallContext[appId=" + appId() + ", tenantId=" + tenantId() + "]"; }
}
