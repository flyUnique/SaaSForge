package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.Objects;

/** The session remains the entry session even when a package contains owners in other tenants or GLOBAL. */
public final class SessionValidatedReleaseAuthorizationAdapter implements LiveReleaseAuthorizationPort {
    private final IamAuthenticationService authentication;
    private final AppContextResolver applications;
    private final RefreshSessionService sessions;
    private final IamAccessRepository permissions;

    public SessionValidatedReleaseAuthorizationAdapter(IamAuthenticationService authentication,
            AppContextResolver applications, RefreshSessionService sessions, IamAccessRepository permissions) {
        this.authentication = Objects.requireNonNull(authentication);
        this.applications = Objects.requireNonNull(applications);
        this.sessions = Objects.requireNonNull(sessions);
        this.permissions = Objects.requireNonNull(permissions);
    }

    @Override public void requireCurrent(ReleaseAccess original, String permission) {
        requireAllCurrent(original, java.util.Set.of(permission));
    }

    @Override public void requireAllCurrent(ReleaseAccess original, java.util.Set<String> permissions) {
        Objects.requireNonNull(original);
        if (permissions == null || permissions.isEmpty()) throw denied();
        var context = original.securityContext();
        if (original.actor().type() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || context.sessionId() == null || !permissions.stream().allMatch(context::hasExplicitPermission)) throw denied();
        var session = sessions.requireActiveSession(context.sessionId());
        if (session.principalType() != PrincipalType.SYS_USER || !original.actor().id().equals(session.principalId())
                || !original.appId().equals(session.appId()) || !original.operationTenantId().equals(session.tenantId())) throw denied();
        var app = applications.requireAppContext(original.appId());
        if (!app.appCode().equals(original.appCode())) throw denied();
        sessions.requireCurrentAuthority(session, app);
        var current = authentication.createSecurityContext(original.actor().id(), original.operationTenantId(), app)
                .withSessionId(context.sessionId());
        if (!current.appId().equals(original.appId()) || !current.tenantId().equals(original.operationTenantId())
                || !permissions.stream().allMatch(current::hasExplicitPermission)
                || !permissions.stream().allMatch(permission -> isActivePermission(original, permission))) throw denied();
    }

    private boolean isActivePermission(ReleaseAccess access, String code) {
        return permissions.findPermissionByCode(access.operationTenantId(), access.appId(), code)
                .filter(permission -> permission.status() == IamPermissionStatus.ACTIVE && code.equals(permission.permissionCode()))
                .filter(permission -> switch (permission.metadataScope()) {
                    case GLOBAL -> permission.appId() == null && permission.tenantId() == null;
                    case APP -> access.appId().equals(permission.appId()) && permission.tenantId() == null;
                    case TENANT -> access.appId().equals(permission.appId())
                            && access.operationTenantId().equals(permission.tenantId());
                }).isPresent();
    }

    private static IllegalArgumentException denied() { return new IllegalArgumentException("METADATA_RELEASE_LIVE_ACCESS_REVOKED"); }
}
