package io.saasforge.fileparsing.application.security;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

/** Shared HTTP user/session validation; trusted App and tenant remain in the supplied authenticated context. */
public final class FileParseHttpUserContexts {
    private FileParseHttpUserContexts() {
    }

    public static SecurityContext requireSession(SecurityContext context, String failureCode) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER || context.actor().actorId() == null
                || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null) {
            throw new SecurityException(failureCode);
        }
        return context;
    }
}
