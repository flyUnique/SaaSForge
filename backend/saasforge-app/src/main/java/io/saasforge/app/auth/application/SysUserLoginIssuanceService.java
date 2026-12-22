package io.saasforge.app.auth.application;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.auth.token.TenantSelectionClaims;
import io.saasforge.app.auth.token.TenantSelectionTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public class SysUserLoginIssuanceService {
    private final IamAuthenticationService authentication;
    private final AuthTokenService tokens;
    private final TenantSelectionTokenService selections;
    private final RefreshSessionService sessions;
    private final Clock clock;
    public SysUserLoginIssuanceService(IamAuthenticationService authentication, AuthTokenService tokens,
            TenantSelectionTokenService selections, RefreshSessionService sessions, Clock clock) {
        this.authentication = Objects.requireNonNull(authentication); this.tokens = Objects.requireNonNull(tokens);
        this.selections = Objects.requireNonNull(selections); this.sessions = Objects.requireNonNull(sessions);
        this.clock = Objects.requireNonNull(clock);
    }
    @Transactional
    public AdminLoginOutcome complete(Long userId, AppClientContext client, SessionAuthenticationOrigin origin, Instant credentialExpiresAt) {
        requireCredential(origin, credentialExpiresAt);
        var tenants = authentication.availableTenants(userId, client.appContext().appId());
        if (tenants.isEmpty()) { throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_TENANT_GRANT_REQUIRED", "该账号尚未获得当前应用的租户授权，请联系管理员"); }
        sessions.requireAuthorityForCreation(new RefreshSessionPrincipal(tenants.getFirst().tenantId(), client.appContext().appId(),
                PrincipalType.SYS_USER, userId, client.clientCode(), origin), client.appContext());
        requireCredential(origin, credentialExpiresAt);
        if (tenants.size() == 1) {
            return issue(authentication.createSecurityContext(userId, tenants.getFirst().tenantId(), client.appContext()), client, origin, credentialExpiresAt);
        }
        var selection = selections.issue(new TenantSelectionClaims(userId, client.appContext().appId(), client.appContext().appCode(),
                client.clientCode(), Set.copyOf(tenants.stream().map(TenantContext::tenantId).toList()), origin, credentialExpiresAt));
        return AdminLoginOutcome.selectionRequired(selection, tenants);
    }

    @Transactional
    public AdminLoginOutcome completeForTenant(Long userId, AppClientContext client, Long tenantId,
            SessionAuthenticationOrigin origin, Instant credentialExpiresAt) {
        requireCredential(origin, credentialExpiresAt);
        if (tenantId == null || tenantId <= 0) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_TENANT_REQUIRED", "外部登录未绑定租户");
        }
        var tenants = authentication.availableTenants(userId, client.appContext().appId());
        var tenant = tenants.stream().filter(candidate -> tenantId.equals(candidate.tenantId())).findFirst()
                .orElseThrow(() -> new ApplicationException(ErrorType.FORBIDDEN, "AUTH_TENANT_DENIED", "账号未获得该租户授权"));
        sessions.requireAuthorityForCreation(new RefreshSessionPrincipal(tenant.tenantId(), client.appContext().appId(),
                PrincipalType.SYS_USER, userId, client.clientCode(), origin), client.appContext());
        requireCredential(origin, credentialExpiresAt);
        return issue(authentication.createSecurityContext(userId, tenant.tenantId(), client.appContext()), client,
                origin, credentialExpiresAt);
    }
    @Transactional
    public AdminLoginOutcome select(TenantSelectionClaims claims, AppClientContext client, Long tenantId) {
        if (!claims.appId().equals(client.appContext().appId()) || !claims.appCode().equals(client.appContext().appCode())
                || !claims.clientCode().equals(client.clientCode())) {
            throw new ApplicationException(ErrorType.UNAUTHORIZED, "AUTH_CLIENT_MISMATCH", "tenant selection client mismatch");
        }
        if (!claims.containsTenant(tenantId)) { throw new ApplicationException(ErrorType.FORBIDDEN, "AUTH_TENANT_DENIED", "tenant is not available"); }
        requireCredential(claims.origin(), claims.externalCredentialExpiresAt());
        sessions.requireAuthorityForCreation(new RefreshSessionPrincipal(tenantId, claims.appId(), PrincipalType.SYS_USER,
                claims.userId(), claims.clientCode(), claims.origin()), client.appContext());
        return issue(authentication.createSecurityContext(claims.userId(), tenantId, client.appContext()), client,
                claims.origin(), claims.externalCredentialExpiresAt());
    }
    private AdminLoginOutcome issue(SecurityContext context, AppClientContext client, SessionAuthenticationOrigin origin, Instant expiry) {
        requireCredential(origin, expiry);
        var session = sessions.create(new CreateRefreshSessionCommand(context, client.refreshClientType(), client.clientCode(), origin));
        return AdminLoginOutcome.authenticated(tokens.issueToken(session.context().withSessionId(session.sessionId())), session);
    }
    private void requireCredential(SessionAuthenticationOrigin origin, Instant expiry) {
        if (origin == null || origin.external() != (expiry != null) || expiry != null && !clock.instant().isBefore(expiry)) {
            throw new AuthTokenException("External credential expired or authentication origin is invalid");
        }
    }
}
