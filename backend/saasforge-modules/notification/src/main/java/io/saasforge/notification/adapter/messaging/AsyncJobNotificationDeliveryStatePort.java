package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.notification.port.NotificationDeliveryJobStatePort;
import io.saasforge.security.ExecutionScope;

import java.util.Objects;
import java.util.Optional;

public final class AsyncJobNotificationDeliveryStatePort implements NotificationDeliveryJobStatePort {
    private final AsyncJobRepository jobs;

    public AsyncJobNotificationDeliveryStatePort(AsyncJobRepository jobs) {
        this.jobs = Objects.requireNonNull(jobs);
    }

    @Override
    public Optional<StoppedJob> lockStoppedJob(Long tenantId, Long sourceAppId, Long deliveryId) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return jobs.findByIdempotencyKey(ExecutionScope.APP, tenantId, sourceAppId,
                        "notification:delivery:" + deliveryId)
                .flatMap(found -> jobs.findByIdForUpdate(tenantId, sourceAppId, found.jobId()))
                .filter(job -> NotificationDeliveryJobPayload.from(job).deliveryId().equals(deliveryId))
                .filter(job -> job.status() == AsyncJobStatus.FAILED || job.status() == AsyncJobStatus.TIMEOUT
                        || job.status() == AsyncJobStatus.CANCELLED)
                .map(job -> new StoppedJob(job.jobId(), "NOTIFICATION_JOB_" + job.status().name(), job.traceId()));
    }
}
