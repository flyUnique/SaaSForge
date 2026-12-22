package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Set;

/** Restores this persisted preview request's session, independently of the earlier candidate author. */
public final class SessionValidatedContractPreviewAccessAdapter implements ContractInstallationPreviewExecutionAccessPort {
    private final IamAuthenticationService authentication;
    private final AppContextResolver applications;
    private final RefreshSessionService sessions;
    private final LiveReleaseAuthorizationPort authorization;
    public SessionValidatedContractPreviewAccessAdapter(IamAuthenticationService authentication,AppContextResolver applications,
            RefreshSessionService sessions,LiveReleaseAuthorizationPort authorization) {
        this.authentication=Objects.requireNonNull(authentication);this.applications=Objects.requireNonNull(applications);
        this.sessions=Objects.requireNonNull(sessions);this.authorization=Objects.requireNonNull(authorization);
    }
    @Override public SecurityContext resolve(ContractInstallationPreviewRepository.Request request) {
        Objects.requireNonNull(request);var session=sessions.requireActiveSession(request.sessionId());
        if(session.principalType()!=PrincipalType.SYS_USER || !session.principalId().equals(request.requestedBy())
                || !session.appId().equals(request.appId()) || !session.tenantId().equals(request.operationTenantId()))
            throw new IllegalArgumentException("METADATA_RELEASE_LIVE_ACCESS_REVOKED");
        var app=applications.requireAppContext(request.appId());
        sessions.requireCurrentAuthority(session,app);
        return authentication.createSecurityContext(request.requestedBy(),request.operationTenantId(),app)
                .withSessionId(request.sessionId());
    }
    @Override public void requireCurrent(SecurityContext original,ContractInstallationPreviewRepository.Purpose purpose) {
        Objects.requireNonNull(purpose);
        authorization.requireAllCurrent(new ReleaseAccess(original.appId(),original.appCode(),original.tenantId(),
                new ReleaseActor(original.actor().actorType(),original.actor().actorId(),null),original),
                Set.of("contract:template:manage",purpose==ContractInstallationPreviewRepository.Purpose.INSTALL
                        ? ReleasePreflightService.INSTALL_PERMISSION : MetadataApplicationPermissions.REVERT));
    }
}
