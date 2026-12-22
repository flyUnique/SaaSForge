package io.saasforge.app.credential.security;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialSecurity;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.function.Consumer;

/** Rechecks the actual session and current IAM grants at security-sensitive credential boundaries. */
public final class CurrentCredentialUser {
    private final RefreshSessionService sessions;
    private final IamAuthenticationService iam;
    private final AppContextResolver apps;

    public CurrentCredentialUser(RefreshSessionService sessions, IamAuthenticationService iam, AppContextResolver apps) {
        this.sessions = Objects.requireNonNull(sessions);
        this.iam = Objects.requireNonNull(iam);
        this.apps = Objects.requireNonNull(apps);
    }

    /** Only trusted stored references may call this; no public DTO supplies the identity. */
    public SecurityContext restore(CredentialScope scope, Long userId, Long sessionId, String... permissions) {
        var session = sessions.requireActiveSession(sessionId);
        if (!session.appId().equals(scope.appId()) || !session.tenantId().equals(scope.tenantId())
                || session.principalType() != PrincipalType.SYS_USER || !session.principalId().equals(userId)) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SESSION_MISMATCH");
        }
        var context = iam.createSecurityContext(userId, scope.tenantId(), apps.requireAppContext(scope.appId())).withSessionId(sessionId);
        return require(context, permissions);
    }

    public SecurityContext requireSession(SecurityContext original) {
        return requireCurrent(original, context -> {
            if (context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER
                    || context.actor().actorType() != PrincipalType.SYS_USER || context.sessionId() == null) {
                throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SESSION_MISMATCH");
            }
        });
    }

    public SecurityContext require(SecurityContext original, String... permissions) {
        if (permissions.length == 0) throw new IllegalArgumentException("CREDENTIAL_PERMISSION_REQUIRED");
        var tenant = new CredentialScope(original.appId(), original.tenantId());
        return requireCurrent(original, context -> {
            for (String permission : permissions) CredentialSecurity.maintainer(context, tenant, permission);
        });
    }

    public SecurityContext requireRecord(SecurityContext original, CredentialScope owner, String action) {
        return requireCurrent(original, context -> CredentialSecurity.recordMaintainer(context, owner, action));
    }

    private SecurityContext requireCurrent(SecurityContext original, Consumer<SecurityContext> requireAuthority) {
        requireAuthority.accept(original);
        var session = sessions.requireActiveSession(original.sessionId());
        if (!session.appId().equals(original.appId()) || !session.tenantId().equals(original.tenantId())
                || session.principalType() != PrincipalType.SYS_USER || !session.principalId().equals(original.actor().actorId())) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SESSION_MISMATCH");
        }
        var current = iam.createSecurityContext(original.actor().actorId(), original.tenantId(), apps.requireAppContext(original.appId()))
                .withSessionId(original.sessionId());
        sessions.requireCurrentContextAuthority(session, current);
        requireAuthority.accept(current);
        return current;
    }
}
