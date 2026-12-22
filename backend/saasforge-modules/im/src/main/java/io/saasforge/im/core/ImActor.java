package io.saasforge.im.core;

import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.AuthenticationMethod;

public record ImActor(ImScope scope, Long principalId, Long sessionId) {
    public ImActor { ImRules.id(principalId); ImRules.id(sessionId); }
    public static ImActor from(SecurityContext context) {
        ImRules.require(context != null && context.actor().actorType() == PrincipalType.SYS_USER
                && context.authMethod() == AuthenticationMethod.BEARER, "IM_AUTHENTICATION_REQUIRED");
        return new ImActor(new ImScope(context.tenantId(), context.appId()),
                context.actor().actorId(), context.sessionId());
    }
}
