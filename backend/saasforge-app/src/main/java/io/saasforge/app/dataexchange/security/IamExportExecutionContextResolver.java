package io.saasforge.app.dataexchange.security;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class IamExportExecutionContextResolver implements ExportExecutionContextResolver {
    private final IamAuthenticationService authentication;
    private final AppContextResolver apps;

    public IamExportExecutionContextResolver(IamAuthenticationService authentication, AppContextResolver apps) {
        this.authentication = authentication;
        this.apps = apps;
    }

    @Override
    public SecurityContext resolve(AsyncJob job) {
        if (job.sourceAppId() == null || job.tenantId() == null || job.requestedBy() == null
                || job.requestedBy().actorType() != PrincipalType.SYS_USER
                || job.requestedBy().actorId() == null) {
            throw new IllegalStateException("export requires an App-bound SYS_USER requester");
        }
        return authentication.createSecurityContext(job.requestedBy().actorId(), job.tenantId(),
                apps.requireAppContext(job.sourceAppId()));
    }
}
