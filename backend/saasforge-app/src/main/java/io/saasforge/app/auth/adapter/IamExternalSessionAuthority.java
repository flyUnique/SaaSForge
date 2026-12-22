package io.saasforge.app.auth.adapter;

import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.authsession.port.ExternalSessionAuthority;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Set;

public final class IamExternalSessionAuthority implements ExternalSessionAuthority {
    private final ExternalIdentityRepository identities;
    private final IamUserRepository users;
    private final DingtalkSsoPolicyRegistry policies;
    private final DirectorySourceRegistry sources;
    private final IamAppClientRepository clients;
    public IamExternalSessionAuthority(ExternalIdentityRepository identities, IamUserRepository users,
            DingtalkSsoPolicyRegistry policies, DirectorySourceRegistry sources, IamAppClientRepository clients) {
        this.identities = Objects.requireNonNull(identities); this.users = Objects.requireNonNull(users);
        this.policies = Objects.requireNonNull(policies); this.sources = Objects.requireNonNull(sources); this.clients = Objects.requireNonNull(clients);
    }
    public void requireCurrent(RefreshSessionPrincipal principal, AppContext app) {
        if (principal.origin().external() && principal.principalType() != PrincipalType.SYS_USER) { throw unavailable(); }
        if (!principal.appId().equals(app.appId())) { throw unavailable(); }
        requireIdentityCurrent(principal.origin(), principal.principalId(), app, principal.clientCode(), false);
    }
    @Override
    public void requireCurrentContext(RefreshSessionPrincipal principal, SecurityContext current) {
        if (!principal.appId().equals(current.appId())
                || principal.principalType() != current.actor().actorType()
                || !principal.principalId().equals(current.actor().actorId())) { throw unavailable(); }
        if (!principal.origin().external()) { return; }
        if (current.actor().actorType() != PrincipalType.SYS_USER
                || !IamUserType.INTERNAL.name().equals(current.actor().userType())) { throw unavailable(); }
        requireExternalIdentityCurrent(principal.origin(), principal.principalId(), current.appContext(),
                principal.clientCode(), false);
    }
    public void requireForCreation(RefreshSessionPrincipal principal, AppContext app) {
        if (principal.origin().external() && principal.principalType() != PrincipalType.SYS_USER || !principal.appId().equals(app.appId())) { throw unavailable(); }
        requireIdentityCurrent(principal.origin(), principal.principalId(), app, principal.clientCode(), true);
    }
    public void requireIdentityCurrent(SessionAuthenticationOrigin origin, Long userId, AppContext app, String clientCode) {
        requireIdentityCurrent(origin, userId, app, clientCode, true);
    }
    private void requireIdentityCurrent(SessionAuthenticationOrigin origin, Long userId, AppContext app, String clientCode, boolean lock) {
        Objects.requireNonNull(origin);
        if (!origin.external()) { return; }
        requireExternalIdentityCurrent(origin, userId, app, clientCode, lock);
        var user = users.findById(userId).orElseThrow(IamExternalSessionAuthority::unavailable);
        if (user.status() != IamUserStatus.ACTIVE || user.userType() != IamUserType.INTERNAL) { throw unavailable(); }
    }
    private void requireExternalIdentityCurrent(SessionAuthenticationOrigin origin, Long userId, AppContext app,
            String clientCode, boolean lock) {
        var policy = policies.require(app.appId(), clientCode);
        var identity = (lock ? identities.findGlobalByIdForUpdate(origin.externalIdentityId()) : identities.findGlobalById(origin.externalIdentityId())).orElseThrow(IamExternalSessionAuthority::unavailable);
        var source = sources.source(origin.sourceCode());
        var client = clients.findByClientCode(clientCode).orElseThrow(IamExternalSessionAuthority::unavailable);
        if (identity.status() != IamExternalIdentity.Status.ACTIVE || !Objects.equals(identity.userId(), userId)
                || identity.authenticationVersion() != origin.authenticationVersion()
                || !identity.sourceKey().sourceCode().equals(origin.sourceCode())
                || !identity.sourceKey().equals(policy.sourceKey()) || !identity.sourceKey().equals(source.key())
                || !app.appId().equals(client.appId()) || !app.appCode().equals(client.appCode())
                || client.status() != IamAppClientStatus.ACTIVE || client.appStatus() != IamAppClientStatus.ACTIVE
                || !Set.of(IamAppClientType.ADMIN_WEB, IamAppClientType.BUSINESS_WEB).contains(client.clientType())) { throw unavailable(); }
    }
    private static AuthTokenException unavailable() { return new AuthTokenException("External identity is inactive, unbound or no longer authorized"); }
}
