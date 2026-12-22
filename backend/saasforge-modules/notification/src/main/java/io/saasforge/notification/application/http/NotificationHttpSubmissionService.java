package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryProperties;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;

/** Atomic owner admission. Job dispatch is delegated to the existing after-commit unified trigger. */
public final class NotificationHttpSubmissionService {
    private final NotificationRepository notifications;
    private final NotificationHttpRepository ledger;
    private final HttpEndpointProfileRepository profiles;
    private final AsyncJobService submissions;
    private final AsyncJobRepository jobs;
    private final NotificationDeliveryProperties properties;
    private final NotificationSecretCodec secrets;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final TransactionTemplate transactions;

    private final io.saasforge.notification.port.NotificationDeliveryRouting routing;

    public NotificationHttpSubmissionService(NotificationRepository notifications, NotificationHttpRepository ledger,
            HttpEndpointProfileRepository profiles, AsyncJobService submissions, AsyncJobRepository jobs,
            NotificationDeliveryProperties properties, NotificationSecretCodec secrets, Supplier<Long> ids,
            Clock clock, TransactionTemplate transactions, io.saasforge.notification.port.NotificationDeliveryRouting routing) {
        this.notifications=notifications; this.ledger=ledger; this.profiles=profiles; this.submissions=submissions;
        this.jobs=jobs; this.properties=properties; this.secrets=secrets; this.routing=java.util.Objects.requireNonNull(routing); this.ids=ids; this.clock=clock; this.transactions=transactions;
    }

    public AsyncJob accept(SecurityContext context, MessageDelivery delivery, String mqBindingCode) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return acceptInTransaction(context,delivery,mqBindingCode);
        return transactions.execute(status -> acceptInTransaction(context,delivery,mqBindingCode));
    }

    private AsyncJob acceptInTransaction(SecurityContext context, MessageDelivery delivery, String mqBindingCode) {
        if (!context.tenantId().equals(delivery.tenantId()) || delivery.channel()!=MessageChannel.HTTP_CALLBACK) throw denied();
        MessageRequest request=notifications.findRequestById(context.tenantId(),context.appId(),delivery.requestId()).orElseThrow(NotificationHttpSubmissionService::denied);
        if (!notifications.lockRequestForDeliveryRecovery(context.tenantId(),context.appId(),request.id())) throw denied();
        var existing=ledger.lockDelivery(context.appId(),context.tenantId(),delivery.id());
        if (existing.isPresent()) {
            var binding=existing.orElseThrow();
            if (binding.activeJobId()==null) throw denied();
            return jobs.findById(context.tenantId(),context.appId(),binding.activeJobId()).orElseThrow(NotificationHttpSubmissionService::denied);
        }
        var mode = java.util.Objects.requireNonNull(routing.resolve(context, mqBindingCode), "delivery mode required");
        SubmitAsyncJobCommand.validateTriggerReference(mode,mqBindingCode);
        MessageChannelAccount account=account(context,delivery);
        HttpEndpointProfile profile=profiles.findById(context.appId(),context.tenantId(),account.httpEndpointProfileId()).orElseThrow(NotificationHttpSubmissionService::denied);
        profile.validateTarget(account.callbackPath(),"POST",headers(delivery.id()));
        var target=profile.resolveTargetUri(account.callbackPath());
        if (target.getRawQuery()!=null) throw denied();
        byte[] body=body(request,delivery,secrets,clock);
        String digest;
        try { digest=NotificationHttpContentIdentity.digest(request,delivery,body); } finally { Arrays.fill(body,(byte)0); }
        var now=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(clock.instant());
        var binding=new NotificationHttpDelivery(ids.get(),context.appId(),context.tenantId(),request.id(),delivery.id(),
                account.id(),account.versionNo(),profile.id(),profile.versionNo(),account.callbackPath(),
                HttpsOrigins.canonical(target),profile.baseUrl().getRawPath(),target.getRawPath(),
                Sha256Digests.framed(target.toASCIIString()),digest,"notification:"+delivery.id(),
                NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot()),1,null,now,now.plus(properties.getExecutionTimeout()),0);
        ledger.insertDelivery(binding);
        var job=submissions.submitOrGet(new SubmitAsyncJobCommand(context.tenantId(),context.appId(),NotificationSendJobHandler.JOB_TYPE,
                "message_delivery",delivery.id().toString(),Map.of("deliveryId",delivery.id().toString()),3,
                "notification:delivery:"+delivery.id()+":http:"+binding.generation(),mode,0,
                properties.getExecutionTimeout(),null,false).withTriggerReference(mqBindingCode),AsyncJobRequester.fromSecurityContext(context),context);
        ledger.updateDelivery(binding.bindJob(job.jobId()),binding.versionNo());
        return job;
    }

    // Package-owned: only verified reconciliation may open another generation.
    NotificationHttpDelivery resume(SecurityContext context,NotificationHttpDelivery previous,AsyncJob oldJob) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || previous.secret()) throw denied();
        var delivery=notifications.findDeliveryById(context.tenantId(),previous.deliveryId()).orElseThrow();
        var account=account(context,delivery);
        var profile=profiles.findById(context.appId(),context.tenantId(),previous.profileId()).orElseThrow();
        if (account.versionNo()!=previous.accountVersion() || !previous.profileId().equals(account.httpEndpointProfileId())
                || !previous.callbackPath().equals(account.callbackPath()) || profile.versionNo()!=previous.profileVersion()) throw denied();
        profile.validateTarget(previous.callbackPath(),"POST",headers(previous.deliveryId()));
        var request=notifications.findRequestById(context.tenantId(),context.appId(),previous.requestId()).orElseThrow();
        byte[] body=body(request,delivery,secrets,clock);
        try { if (!previous.bodyDigest().equals(Sha256Digests.bytes(body))) throw denied(); } finally { Arrays.fill(body,(byte)0); }
        var now=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(clock.instant());
        var next=previous.nextGeneration(now,now.plus(properties.getExecutionTimeout()));
        var job=submissions.submitOrGet(new SubmitAsyncJobCommand(context.tenantId(),context.appId(),NotificationSendJobHandler.JOB_TYPE,
                "message_delivery",delivery.id().toString(),Map.of("deliveryId",delivery.id().toString()),3,
                "notification:delivery:"+delivery.id()+":http:"+next.generation(),oldJob.triggerMode(),0,properties.getExecutionTimeout(),null,false)
                .withTriggerReference(oldJob.triggerReference()),AsyncJobRequester.fromSecurityContext(context),context);
        next=next.bindJob(job.jobId());ledger.updateDelivery(next,previous.versionNo());return next;
    }

    private MessageChannelAccount account(SecurityContext context,MessageDelivery delivery) {
        if (delivery.channelAccountId()==null || delivery.recipientType()!=RecipientType.HTTP_CALLBACK_TARGET
                || !delivery.channelAccountId().toString().equals(delivery.recipientId())) throw denied();
        return notifications.findChannelAccountById(context.appId(),context.tenantId(),delivery.channelAccountId())
                .filter(a -> a.channel()==MessageChannel.HTTP_CALLBACK && a.status()==MessageChannelAccountStatus.ENABLED)
                .orElseThrow(NotificationHttpSubmissionService::denied);
    }

    public static Map<String,String> headers(Long deliveryId) {
        return Map.of("Content-Type","application/json","Idempotency-Key","notification:"+deliveryId,"X-Request-Id","notification:"+deliveryId);
    }

    public static byte[] body(MessageRequest request, MessageDelivery delivery, NotificationSecretCodec secrets, Clock clock) {
        String title=delivery.subjectSnapshot(); String content=delivery.bodySnapshot();
        if (NotificationSecretCodec.isErased(delivery.channelPayloadSnapshot())) throw new IllegalStateException("NOTIFICATION_SECRET_UNAVAILABLE");
        if (NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())) {
            var clear=new JsonMapper().readTree(secrets.open(delivery.tenantId(),request.sourceAppId(),delivery.id(),delivery.channelPayloadSnapshot(),clock.instant()));
            title=clear.path("subject").isNull()?null:clear.path("subject").asString(); content=clear.path("body").asString();
        }
        return NotificationHttpEnvelope.encode(delivery.id(),delivery.templateCode(),request.createdAt(),title,content,delivery.contentFormat());
    }
    private static IllegalStateException denied() { return new IllegalStateException("NOTIFICATION_HTTP_ADMISSION_DENIED"); }
}
