package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatarelease.adapter.async.AsyncJobPreparationExecutionAdapter;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler.InstallationAccessResolver;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import java.time.Clock;
import java.util.Objects;

/** Composes the task fence with current initiating-session authorization. */
public final class SessionValidatedPreparationExecutionAdapter implements PreparationExecutionPort {
    private final InstallationAccessResolver requester;
    private final AsyncJobPreparationExecutionAdapter tasks;

    public SessionValidatedPreparationExecutionAdapter(AsyncJobRepository jobs, Clock clock,
            InstallationAccessResolver requester) {
        this.requester = Objects.requireNonNull(requester);
        this.tasks = new AsyncJobPreparationExecutionAdapter(jobs, clock);
    }

    @Override
    public void requireCurrent(Execution execution, boolean lock) {
        var job = tasks.requireCurrentJob(execution, lock);
        var access = execution.access();
        var current = requester.resolve(job, execution.installationId());
        if (!current.appId().equals(access.appId())
                || !current.operationTenantId().equals(access.operationTenantId())
                || !current.actor().equals(access.actor())
                || access.securityContext().sessionId() == null
                || !access.securityContext().sessionId().equals(current.securityContext().sessionId())
                || !current.securityContext().hasPermission(ReleasePreflightService.INSTALL_PERMISSION)) {
            throw new IllegalStateException("METADATA_RELEASE_JOB_REQUESTER_ACCESS_CHANGED");
        }
    }
}
