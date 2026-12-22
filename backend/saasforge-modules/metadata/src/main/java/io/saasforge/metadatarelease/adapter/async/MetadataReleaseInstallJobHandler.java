package io.saasforge.metadatarelease.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

public final class MetadataReleaseInstallJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "METADATA_RELEASE_INSTALL";
    public static final String BIZ_TYPE = "METADATA_RELEASE_INSTALLATION";
    private static final String PLAN_REVISION = "planRevision";
    private static final int MAX_STEPS_PER_EXECUTION = 100;
    private static final Duration MAX_EXECUTION_SLICE = Duration.ofSeconds(20);

    private final ReleaseInstallationService installations;
    private final InstallationAccessResolver accessResolver;
    private final Clock clock;
    private final AsyncJobProgressService progress;

    public MetadataReleaseInstallJobHandler(
            ReleaseInstallationService installations,
            InstallationAccessResolver accessResolver,
            Clock clock,
            AsyncJobProgressService progress
    ) {
        this.installations = Objects.requireNonNull(installations, "installations");
        this.accessResolver = Objects.requireNonNull(accessResolver, "accessResolver");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.progress = Objects.requireNonNull(progress, "progress");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job");
        if (!BIZ_TYPE.equals(job.bizType())) {
            return AsyncJobResult.permanentFailure("METADATA_RELEASE_JOB_BIZ_TYPE_INVALID");
        }
        Long installationId = positiveLong(job.bizId(), "installationId");
        long planRevision = positiveLong(job.payload().get(PLAN_REVISION), PLAN_REVISION);
        ReleaseAccess access = accessResolver.resolve(job, installationId);
        if (!job.sourceAppId().equals(access.appId())
                || !job.tenantId().equals(access.operationTenantId())) {
            return AsyncJobResult.permanentFailure("METADATA_RELEASE_JOB_SCOPE_MISMATCH");
        }
        var deadline = clock.instant().plus(MAX_EXECUTION_SLICE);
        var snapshot = installations.progress(access, installationId, planRevision, job.jobId());
        for (int step = 0; step < MAX_STEPS_PER_EXECUTION; step++) {
            if (!saveProgress(job, snapshot)) {
                return AsyncJobResult.failure("METADATA_RELEASE_EXECUTION_INTERRUPTED");
            }
            try {
                installations.installNext(access, installationId, planRevision, job.jobId(),job.attempts());
            } catch (RuntimeException failure) {
                try {
                    saveProgress(job, installations.progress(access, installationId, planRevision, job.jobId()));
                } catch (RuntimeException progressFailure) {
                    failure.addSuppressed(progressFailure);
                }
                throw failure;
            }
            var next = installations.progress(access, installationId, planRevision, job.jobId());
            if (!saveProgress(job, next)) {
                return AsyncJobResult.failure("METADATA_RELEASE_EXECUTION_INTERRUPTED");
            }
            if (java.util.Set.of(InstallationState.READY,InstallationState.CHECK_REQUIRED,InstallationState.APPROVAL_REQUIRED,
                    InstallationState.PREVIEW_REQUIRED,InstallationState.BLOCKED).contains(next.state())) {
                return AsyncJobResult.success(result(installationId, planRevision, next));
            }
            if (next.completedResources() <= snapshot.completedResources()
                    || !clock.instant().isBefore(deadline)) {
                return AsyncJobResult.rescheduleAt(clock.instant().plusSeconds(1),
                        result(installationId, planRevision, next));
            }
            snapshot = next;
        }
        return AsyncJobResult.rescheduleAt(clock.instant().plusSeconds(1),
                result(installationId, planRevision, snapshot));
    }

    private boolean saveProgress(AsyncJob job, ReleaseInstallationService.InstallationProgress snapshot) {
        return progress.updateRunningProgressIfAttemptMatches(
                job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), snapshot.percent(),
                "已安装 " + snapshot.completedResources() + "/" + snapshot.totalResources() + " 项").isPresent();
    }

    private static Map<String, Object> result(
            Long installationId, long planRevision, ReleaseInstallationService.InstallationProgress progress
    ) {
        return Map.of("installationId", installationId.toString(), "planRevision", Long.toString(planRevision),
                "state", progress.state().name(), "completedResources", progress.completedResources(),
                "totalResources", progress.totalResources());
    }

    private static Long positiveLong(Object value, String field) {
        return io.saasforge.common.json.LongValueContract.positiveString(value,field);
    }

    @FunctionalInterface
    public interface InstallationAccessResolver {
        ReleaseAccess resolve(AsyncJob job, Long installationId);
    }
}
