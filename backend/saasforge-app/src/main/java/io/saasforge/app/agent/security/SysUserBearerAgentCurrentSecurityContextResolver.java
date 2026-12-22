package io.saasforge.app.agent.security;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.mybatis.spring.SqlSessionTemplate;

import java.util.List;
import java.util.Objects;

public final class SysUserBearerAgentCurrentSecurityContextResolver
        implements AgentCurrentSecurityContextResolver {

    private static final String ACTIVE = "ACTIVE";

    private final SqlSessionTemplate sqlSessions;
    private final RefreshSessionService refreshSessionService;
    private final IamAppRepository appRepository;
    private final IamAuthenticationService iamAuthenticationService;

    public SysUserBearerAgentCurrentSecurityContextResolver(
            RefreshSessionService refreshSessionService,
            IamAppRepository appRepository,
            IamAuthenticationService iamAuthenticationService,
            SqlSessionTemplate sqlSessions) {
        this.sqlSessions = Objects.requireNonNull(sqlSessions, "sqlSessions must not be null");
        this.refreshSessionService =
                Objects.requireNonNull(
                        refreshSessionService, "refreshSessionService must not be null");
        this.appRepository =
                Objects.requireNonNull(appRepository, "appRepository must not be null");
        this.iamAuthenticationService =
                Objects.requireNonNull(
                        iamAuthenticationService, "iamAuthenticationService must not be null");
    }

    @Override
    public SecurityContext resolve(AgentRunIdentitySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        try {
            requireSysUserBearer(snapshot);
            // A caller may already hold a transaction and have waited for a runtime lock.
            // Discard MyBatis first-level reads so revocations committed during that wait are
            // visible.
            sqlSessions.clearCache();
            RefreshSession session =
                    refreshSessionService.requireActiveSession(snapshot.sessionId());
            requireSessionMatchesSnapshot(session, snapshot);
            AppContext currentApp = currentAppContext(snapshot.sourceAppId());
            refreshSessionService.requireCurrentAuthority(session, currentApp);
            SecurityContext current =
                    iamAuthenticationService.createSecurityContext(
                            snapshot.principalId(), snapshot.tenantId(), currentApp);
            requireCurrentContextMatchesSnapshot(current, snapshot);
            return new SecurityContext(
                    current.tenantContext(),
                    current.appContext(),
                    current.tenantIds(),
                    current.actor(),
                    current.roleCodes(),
                    current.permissionCodes(),
                    current.dataScopes(),
                    current.primaryOrgId(),
                    current.orgIds(),
                    current.positionIds(),
                    snapshot.traceId(),
                    AuthenticationMethod.BEARER,
                    snapshot.sessionId());
        } catch (AgentIdentityUnavailableException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new AgentIdentityUnavailableException(exception);
        }
    }

    private static void requireSysUserBearer(AgentRunIdentitySnapshot snapshot) {
        if (snapshot.principalType() != PrincipalType.SYS_USER
                || snapshot.authenticationMethod() != AuthenticationMethod.BEARER
                || snapshot.sessionId() == null) {
            throw new AgentIdentityUnavailableException();
        }
    }

    private static void requireSessionMatchesSnapshot(
            RefreshSession session, AgentRunIdentitySnapshot snapshot) {
        if (!snapshot.sessionId().equals(session.id())
                || !snapshot.sourceAppId().equals(session.appId())
                || !snapshot.tenantId().equals(session.tenantId())
                || snapshot.principalType() != session.principalType()
                || !snapshot.principalId().equals(session.principalId())) {
            throw new AgentIdentityUnavailableException();
        }
    }

    private AppContext currentAppContext(Long sourceAppId) {
        List<IamApp> apps = appRepository.findByIds(List.of(sourceAppId));
        if (apps.size() != 1) {
            throw new AgentIdentityUnavailableException();
        }
        IamApp app = apps.getFirst();
        if (!sourceAppId.equals(app.appId()) || !ACTIVE.equals(app.status())) {
            throw new AgentIdentityUnavailableException();
        }
        return new AppContext(app.appId(), app.appCode(), app.appName(), 0L);
    }

    private static void requireCurrentContextMatchesSnapshot(
            SecurityContext current, AgentRunIdentitySnapshot snapshot) {
        if (!snapshot.sourceAppId().equals(current.appId())
                || !snapshot.tenantId().equals(current.tenantId())
                || current.actor().actorType() != PrincipalType.SYS_USER
                || !snapshot.principalId().equals(current.actor().actorId())
                || current.authMethod() != AuthenticationMethod.BEARER) {
            throw new AgentIdentityUnavailableException();
        }
    }
}
