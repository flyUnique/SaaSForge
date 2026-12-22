package io.saasforge.notification.application;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.security.SecurityContext;

/** Reads notification-owned persisted facts without depending on its scheduling application service. */
public final class NotificationConfiguredRouteQuery {
    private final NotificationRepository notifications;
    private final AsyncJobRepository jobs;
    private final MetadataRevisionRepository history;
    private final MetadataPublicationHeadRepository heads;
    private final MessageEventRuleMetadataSchema schema;
    private final NotificationHttpRepository httpDeliveries;
    public NotificationConfiguredRouteQuery(NotificationRepository notifications, AsyncJobRepository jobs,
            MetadataRevisionRepository history, MetadataPublicationHeadRepository heads, MessageEventRuleMetadataSchema schema, NotificationHttpRepository httpDeliveries) {
        this.notifications = notifications; this.jobs = jobs; this.history = history; this.heads = heads; this.schema = schema; this.httpDeliveries = httpDeliveries;
    }
    public void requireForJob(SecurityContext context, Long deliveryId, Long jobId, String bindingCode) {
        if (context == null || context.authMethod() != io.saasforge.security.AuthenticationMethod.SYSTEM_EXECUTION
                || bindingCode == null || deliveryId == null || jobId == null) throw invalid();
        var job = jobs.lockById(io.saasforge.security.ExecutionScope.APP, context.tenantId(), context.appId(), jobId).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (job.executionScope() != io.saasforge.security.ExecutionScope.APP
                || !context.tenantId().equals(job.tenantId()) || !context.appId().equals(job.sourceAppId())
                || job.status() != io.saasforge.asynctask.core.AsyncJobStatus.PENDING || job.attempts() != 0
                || job.triggerMode() != io.saasforge.asynctask.core.AsyncJobTriggerMode.MQ
                || !job.requestedBy().equals(io.saasforge.asynctask.core.AsyncJobRequester.system())
                || !"notification.send-delivery".equals(job.jobType()) || !"message_delivery".equals(job.bizType())
                || !deliveryId.toString().equals(job.bizId()) || !deliveryId.toString().equals(job.payload().get("deliveryId"))
                || !bindingCode.equals(job.triggerReference())) throw invalid();
        var delivery = notifications.findDeliveryById(context.tenantId(), deliveryId).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (!context.tenantId().equals(delivery.tenantId()) || delivery.status() != io.saasforge.notification.domain.MessageDeliveryStatus.PENDING) throw invalid();
        if (delivery.channel() == io.saasforge.notification.domain.MessageChannel.HTTP_CALLBACK) {
            // MQ admission occurs before the new Job is bound, in the same owner transaction.
            // Rule authority admits only the initial unbound HTTP generation, never a replay.
            var accepted = httpDeliveries.findDelivery(context.appId(), context.tenantId(), deliveryId)
                    .orElseThrow(NotificationConfiguredRouteQuery::invalid);
            if (!context.appId().equals(accepted.sourceAppId()) || !context.tenantId().equals(accepted.tenantId())
                    || !deliveryId.equals(accepted.deliveryId()) || !delivery.requestId().equals(accepted.requestId())
                    || !accepted.accountId().equals(delivery.channelAccountId()) || accepted.generation() != 1
                    || accepted.activeJobId() != null || accepted.versionNo() != 0
                    || !("notification:delivery:" + deliveryId + ":http:1").equals(job.idempotencyKey())) throw invalid();
        } else if (!("notification:delivery:" + deliveryId).equals(job.idempotencyKey())) {
            throw invalid();
        }
        var request = notifications.findRequestById(context.tenantId(), context.appId(), delivery.requestId()).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (!request.sourceAppId().equals(context.appId()) || !request.tenantId().equals(context.tenantId())
                || request.requestSource() != io.saasforge.notification.domain.MessageRequestSource.EVENT
                || request.ruleRevisionId() == null || request.ruleId() == null || request.sourceEventId() == null
                || !bindingCode.equals(request.mqBindingCode()) || !"SYSTEM".equals(request.createdByType()) || request.createdById() != null
                || !context.executionReference().equals(request.executionReference())) throw invalid();
        var visible = notifications.findEventRuleById(context.appId(), context.tenantId(), request.ruleId()).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        var rule = notifications.lockExactEventRule(context.appId(), visible.tenantId(), visible.id()).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (!rule.appId().equals(context.appId()) || rule.tenantId() != null && !rule.tenantId().equals(context.tenantId())
                || rule.status() != io.saasforge.notification.domain.MessageEventRuleStatus.ENABLED || !bindingCode.equals(rule.mqBindingCode())) throw invalid();
        var identity = MessageEventRulePublicationCoordinator.identity(rule);
        var head = heads.find(identity).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (!request.ruleRevisionId().equals(head.publishedRevisionId()) || !heads.wasPublished(identity, request.ruleRevisionId())) throw invalid();
        var revision = (rule.tenantId() == null ? history.findApp(context.appId(), identity.resourceType(), identity.resourceKey(), request.ruleRevisionId())
                : history.findTenant(context.appId(), rule.tenantId(), identity.resourceType(), identity.resourceKey(), request.ruleRevisionId())).orElseThrow(NotificationConfiguredRouteQuery::invalid);
        if (!identity.equals(revision.identity()) || revision.snapshot() == null || !bindingCode.equals(schema.content(revision.snapshot()).mqBindingCode())) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("NOTIFICATION_CONFIGURED_SOURCE_INVALID"); }
}
