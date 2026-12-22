package io.saasforge.app.credentials.maintenance;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.notification.application.NotificationSecretCleanupService;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;
import io.saasforge.verification.application.VerificationSecretCleanupService;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Each execution is bounded; existing async rescheduling drains remaining persisted candidates. */
public final class CredentialMaintenanceAsyncJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE = "credential_secret_maintenance";
    private static final int BATCH_SIZE = 200;
    private static final Set<String> SCHEDULE_PAYLOAD_KEYS = Set.of("scheduleId", "triggerRecordId", "scheduledFireAt",
            "clusterPolicy", "nodeId", "fireInstanceKey");
    private final VerificationSecretCleanupService verification;
    private final NotificationSecretCleanupService notification;
    private final Clock clock;

    public CredentialMaintenanceAsyncJobHandler(VerificationSecretCleanupService verification,
            NotificationSecretCleanupService notification, Clock clock) {
        this.verification = Objects.requireNonNull(verification, "verification must not be null");
        this.notification = Objects.requireNonNull(notification, "notification must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public boolean supportsExecutionScope(ExecutionScope scope) {
        return scope == ExecutionScope.PLATFORM;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        if (job.executionScope() != ExecutionScope.PLATFORM || job.sourceAppId() != null
                || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(job.tenantId())) {
            return AsyncJobResult.permanentFailure("CREDENTIAL_MAINTENANCE_SCOPE_INVALID");
        }
        if (!SCHEDULE_PAYLOAD_KEYS.containsAll(job.payload().keySet())) {
            return AsyncJobResult.permanentFailure("CREDENTIAL_MAINTENANCE_PAYLOAD_INVALID");
        }
        var now = clock.instant();
        int verificationCandidates = verification.expireAndClearBatch(now, BATCH_SIZE);
        int notificationCandidates = notification.expireAndClearBatch(now, BATCH_SIZE);
        Map<String, Object> counts = Map.of("verificationCandidateCount", verificationCandidates,
                "notificationCandidateCount", notificationCandidates);
        // Erased secrets leave the candidate sets. A retry or continuation resumes from remaining rows.
        return verificationCandidates == BATCH_SIZE || notificationCandidates == BATCH_SIZE
                ? AsyncJobResult.rescheduleAt(clock.instant(), counts) : AsyncJobResult.success(counts);
    }
}
