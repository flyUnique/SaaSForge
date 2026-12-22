package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import java.util.Objects;

/** Revalidates the actual initiating session; the worker executor remains a separate SYSTEM fact. */
public final class MetadataInstallRequesterAccessResolver implements MetadataReleaseInstallJobHandler.InstallationAccessResolver {
    private final IamAuthenticationService authentication;
    private final AppContextResolver applications;
    private final RefreshSessionService sessions;

    public MetadataInstallRequesterAccessResolver(IamAuthenticationService authentication, AppContextResolver applications,
            RefreshSessionService sessions) {
        this.authentication = Objects.requireNonNull(authentication);
        this.applications = Objects.requireNonNull(applications);
        this.sessions = Objects.requireNonNull(sessions);
    }

    @Override
    public ReleaseAccess resolve(AsyncJob job, Long installationId) {
        if (job.requestedBy().actorType() != PrincipalType.SYS_USER || job.requestedBy().actorId() == null)
            throw new IllegalArgumentException("METADATA_RELEASE_JOB_REQUESTER_UNSUPPORTED");
        Object value = job.payload().get("requesterSessionId");
        if (!(value instanceof String encoded) || !encoded.matches("[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("METADATA_RELEASE_JOB_SESSION_INVALID");
        final Long sessionId;
        try { sessionId = Long.valueOf(encoded); }
        catch (NumberFormatException invalid) { throw new IllegalArgumentException("METADATA_RELEASE_JOB_SESSION_INVALID", invalid); }
        var session = sessions.requireActiveSession(sessionId);
        if (session.principalType() != PrincipalType.SYS_USER || !session.principalId().equals(job.requestedBy().actorId())
                || !session.appId().equals(job.sourceAppId()) || !session.tenantId().equals(job.tenantId()))
            throw new IllegalArgumentException("METADATA_RELEASE_JOB_SESSION_SCOPE_MISMATCH");
        var app = applications.requireAppContext(job.sourceAppId());
        sessions.requireCurrentAuthority(session, app);
        var context = authentication.createSecurityContext(job.requestedBy().actorId(), job.tenantId(), app).withSessionId(sessionId);
        return new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(PrincipalType.SYS_USER, job.requestedBy().actorId(), null), context);
    }
}
