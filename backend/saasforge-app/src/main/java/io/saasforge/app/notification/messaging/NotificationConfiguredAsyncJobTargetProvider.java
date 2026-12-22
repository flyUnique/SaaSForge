package io.saasforge.app.notification.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobAdmission;
import io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.NotificationConfiguredRouteQuery;

public final class NotificationConfiguredAsyncJobTargetProvider implements ConfiguredAsyncJobTargetProvider {
    private final NotificationConfiguredRouteQuery routes;
    public NotificationConfiguredAsyncJobTargetProvider(NotificationConfiguredRouteQuery routes) { this.routes = routes; }
    @Override public boolean supports(AsyncJob job) { return NotificationSendJobHandler.JOB_TYPE.equals(job.jobType()); }
    @Override public MessageTargetSelector select(AsyncJobAdmission admission) {
        var job = admission.job();
        Long deliveryId = io.saasforge.common.json.LongValueContract.positiveString(job.payload().get("deliveryId"), "deliveryId");
        return new MessageTargetSelector.ConfiguredTarget(job.triggerReference(), (command, code) -> {
            if (!job.tenantId().equals(command.tenantId()) || !job.sourceAppId().equals(command.sourceAppId())
                    || command.executionScope() != job.executionScope() || !"async-job".equals(command.channelCode())
                    || !("async-job:" + job.jobId()).equals(command.messageKey())) throw new IllegalArgumentException("NOTIFICATION_CONFIGURED_SOURCE_INVALID");
            routes.requireForJob(admission.authorization(), deliveryId, job.jobId(), code);
        });
    }
}
