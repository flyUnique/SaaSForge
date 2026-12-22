package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.notification.application.NotificationDeliveryRecoveryService;
import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;
import io.saasforge.notification.port.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

/** Repairs terminal local state only; never calls a notification channel. */
public final class NotificationDeliveryJobRecovery implements AsyncJobHook, AsyncJobReconciliationContributor {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationDeliveryJobRecovery.class);
    private final NotificationRepository repository;
    private final NotificationDeliveryRecoveryService recovery;
    private long cursor;

    public NotificationDeliveryJobRecovery(NotificationRepository repository, NotificationDeliveryRecoveryService recovery) {
        this.repository = Objects.requireNonNull(repository);
        this.recovery = Objects.requireNonNull(recovery);
    }

    @Override
    public void onFailed(AsyncJob job) {
        if (NotificationSendJobHandler.JOB_TYPE.equals(job.jobType())) {
            Long deliveryId = NotificationDeliveryJobPayload.from(job).deliveryId();
            recovery.reconcile(new NotificationDeliveryRecoveryReference(job.tenantId(), job.sourceAppId(), deliveryId),job.jobId());
        }
    }

    @Override
    public void onCancelled(AsyncJob job) {
        onFailed(job);
    }

    @Override
    public synchronized void reconcile(int limit) {
        if (limit < 1) { return; }
        var batch = repository.findDeliveryRecoveryCandidates(cursor, Math.min(limit, 100));
        if (batch.isEmpty() && cursor != 0) {
            cursor = 0;
            batch = repository.findDeliveryRecoveryCandidates(cursor, Math.min(limit, 100));
        }
        for (var reference : batch) {
            cursor = reference.deliveryId();
            try {
                recovery.reconcile(reference);
            } catch (RuntimeException failure) {
                LOG.warn("notificationTerminalRecoveryDeferred deliveryId={} errorType={}",
                        reference.deliveryId(), failure.getClass().getSimpleName());
            }
        }
    }
}
