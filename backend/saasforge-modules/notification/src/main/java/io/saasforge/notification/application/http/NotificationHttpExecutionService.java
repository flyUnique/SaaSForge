package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpInvocationLifecycle;
import io.saasforge.notification.adapter.channel.http.HttpCallbackMessageChannelPort;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.http.NotificationDeliveryExecution;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Supplier;

/** Owns HTTP effects. All database fences are short transactions; network and OAuth waits run outside them. */
public final class NotificationHttpExecutionService {
    private final NotificationRepository notifications;
    private final NotificationHttpRepository ledger;
    private final AsyncJobRepository jobs;
    private final HttpEndpointProfileRepository profiles;
    private final NotificationHttpSubmissionService submissions;
    private final NotificationExecutionContextPort contexts;
    private final NotificationSecretCodec secrets;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final HttpCallbackMessageChannelPort channel;

    public NotificationHttpExecutionService(NotificationRepository notifications,NotificationHttpRepository ledger,
            AsyncJobRepository jobs,HttpEndpointProfileRepository profiles,NotificationHttpSubmissionService submissions,
            HttpInvocationService http,NotificationExecutionContextPort contexts,NotificationSecretCodec secrets,
            Supplier<Long> ids,Clock clock,TransactionTemplate transactions) {
        this.notifications=notifications;this.ledger=ledger;this.jobs=jobs;this.profiles=profiles;this.submissions=submissions;
        this.contexts=contexts;this.secrets=secrets;this.ids=ids;this.clock=clock;this.transactions=transactions;
        this.channel=new HttpCallbackMessageChannelPort(http,this::invocation);
    }

    public HttpCallbackMessageChannelPort channel() { return channel; }

    /** The list has already checked the parent requests. Read only scoped HTTP bindings. */
    public Map<Long, Long> activeJobIds(SecurityContext context, List<Long> deliveryIds) {
        return ledger.findJobBindings(context.appId(), context.tenantId(), deliveryIds).stream()
                .filter(binding -> binding.activeJobId() != null)
                .collect(Collectors.toMap(NotificationHttpRepository.JobBinding::deliveryId,
                        NotificationHttpRepository.JobBinding::activeJobId));
    }

    public Long activeJobId(SecurityContext context,Long deliveryId) {
        delivery(context,deliveryId);
        return ledger.findDelivery(context.appId(),context.tenantId(),deliveryId).map(NotificationHttpDelivery::activeJobId).orElse(null);
    }

    public boolean isHttpDelivery(Long appId,Long tenantId,Long deliveryId) {
        return notifications.findDeliveryById(tenantId,deliveryId).filter(d -> d.channel()==MessageChannel.HTTP_CALLBACK)
                .flatMap(d -> notifications.findRequestById(tenantId,appId,d.requestId())).isPresent();
    }

    public AsyncJobResult handle(AsyncJob submitted) {
        try {
            Long deliveryId=deliveryId(submitted);
            var context=restore(submitted);
            var execution=transactions.execute(status -> claim(submitted,deliveryId));
            MessageDelivery delivery=execution==null?delivery(context,deliveryId):dispatch(new DispatchMessageDeliveryCommand(context,deliveryId,null,execution));
            if (delivery.status()==MessageDeliveryStatus.SENT || delivery.status()==MessageDeliveryStatus.DELIVERED) {
                return AsyncJobResult.success(Map.of("deliveryId",delivery.id().toString(),"status",delivery.status().name()));
            }
            if (delivery.status()==MessageDeliveryStatus.RETRYING) return AsyncJobResult.failure("NOTIFICATION_HTTP_NOT_SENT");
            return AsyncJobResult.permanentFailure("NOTIFICATION_HTTP_"+delivery.status().name());
        } catch (RuntimeException failure) {
            // The next reconciliation pass can finish a durable RETURNED fact or preserve UNKNOWN.
            try { reconcile(submitted.sourceAppId(),submitted.tenantId(),deliveryId(submitted),submitted.jobId()); }
            catch (RuntimeException deferred) { /* Database recovery stays with the unified contributor. */ }
            return AsyncJobResult.permanentFailure("NOTIFICATION_HTTP_EXECUTION_FENCED");
        }
    }

    public MessageDelivery dispatch(DispatchMessageDeliveryCommand command) {
        var context=command.context();
        var current=delivery(context,command.deliveryId());
        if (command.execution()==null) {
            var request = notifications.findRequestById(context.tenantId(), context.appId(), current.requestId())
                    .orElseThrow(() -> denied("NOTIFICATION_HTTP_SCOPE_INVALID"));
            submissions.accept(context,current,request.mqBindingCode());
            return delivery(context,current.id());
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw denied("HTTP_NETWORK_TRANSACTION_FORBIDDEN");
        var execution=command.execution();
        String title=current.subjectSnapshot(); String content=current.bodySnapshot();
        var send=new SendMessageCommand(context.tenantId(),context.appId(),current.id(),MessageChannel.HTTP_CALLBACK,current.contentFormat(),
                channel.providerCode(),current.channelAccountId(),current.recipientType(),current.recipientId(),null,null,false,
                title,content,null,null,Map.of(),context.traceId(),null,null,Map.of(),null,execution);
        var result=channel.send(send);
        return transactions.execute(status -> publish(context,execution,current.id(),result,false));
    }

    private NotificationDeliveryExecution claim(AsyncJob submitted,Long deliveryId) {
        var job=lockJob(submitted.sourceAppId(),submitted.tenantId(),submitted.jobId());
        requireRunning(job,submitted.attempts());
        var context=restore(job);
        var found=delivery(context,deliveryId);
        lockRoot(context,found.requestId());
        found=delivery(context,deliveryId);
        var binding=ledger.lockDelivery(context.appId(),context.tenantId(),deliveryId).orElseThrow(() -> denied("HTTP_BINDING_REQUIRED"));
        requireCurrent(binding,job);
        var calls=ledger.attempts(context.appId(),context.tenantId(),binding.id());
        var previous=calls.stream().filter(a -> a.generation()==binding.generation()).reduce((a,b)->b).orElse(null);
        if (previous!=null && (previous.phase()==NotificationHttpPhase.RETURNED || previous.phase()==NotificationHttpPhase.PUBLISHED)) {
            publish(context,execution(previous),deliveryId,null,false); return null;
        }
        if (previous!=null && (previous.phase()==NotificationHttpPhase.DISPATCHED || previous.phase()==NotificationHttpPhase.UNKNOWN)) {
            publish(context,execution(previous),deliveryId,unknown(),false); return null;
        }
        if (!active(found)) return null;
        if (binding.secret() && NotificationSecretCodec.isErased(found.channelPayloadSnapshot())) {
            save(context,found,found.markFailedPermanently("NOTIFICATION_SECRET_EXPIRED","HTTP request was not sent",null,clock.instant()));return null;
        }
        if (!clock.instant().isBefore(binding.generationDeadline()) || job.timeoutAt()!=null && !clock.instant().isBefore(job.timeoutAt())) {
            save(context,found,found.markFailedPermanently("HTTP_DEADLINE_EXCEEDED","HTTP generation deadline expired",null,clock.instant())); return null;
        }
        if (previous!=null && previous.physicalAttempt()==job.attempts()) {
            if (previous.phase()==NotificationHttpPhase.PREPARED) return execution(previous);
            return null;
        }
        if (previous!=null && previous.phase()==NotificationHttpPhase.PREPARED) ledger.updateAttempt(previous.terminated(clock.instant()),previous.phase());
        var sending=found.markSending(clock.instant());
        if (!cas(context,found,sending)) throw denied("HTTP_DELIVERY_CLAIM_LOST");
        Instant deadline=min(binding.generationDeadline(),job.timeoutAt());
        if (NotificationSecretCodec.isSecret(sending.channelPayloadSnapshot())) deadline=min(deadline,NotificationSecretCodec.deadline(sending.channelPayloadSnapshot()));
        var attempt=NotificationHttpAttempt.prepare(ids.get(),context.appId(),context.tenantId(),binding.id(),binding.generation(),job.jobId(),
                job.attempts(),UUID.randomUUID().toString(),sending.versionNo(),deadline,clock.instant());
        ledger.insertAttempt(attempt);
        return execution(attempt);
    }

    private HttpCallbackMessageChannelPort.Invocation invocation(SendMessageCommand command) {
        var execution=Objects.requireNonNull(command.execution());
        var context=transactions.execute(status -> authorize(command.sourceAppId(),command.tenantId(),command.deliveryId(),execution,true));
        var binding=ledger.findDelivery(command.sourceAppId(),command.tenantId(),command.deliveryId()).orElseThrow();
        var request=notifications.findRequestById(command.tenantId(),command.sourceAppId(),binding.requestId()).orElseThrow();
        var source=delivery(context,command.deliveryId());
        byte[] body=binding.secret()?NotificationHttpSubmissionService.body(request,source,secrets,clock)
                :NotificationHttpEnvelope.encode(command.deliveryId(),source.templateCode(),request.createdAt(),command.subject(),command.body(),command.contentFormat());
        if (!binding.bodyDigest().equals(NotificationHttpContentIdentity.digest(request,source,body))) { Arrays.fill(body,(byte)0); throw denied("HTTP_CONTENT_CHANGED"); }
        var lifecycle=new HttpInvocationLifecycle() {
            @Override public void beforeDispatch() {
                transactions.executeWithoutResult(status -> {
                    authorize(command.sourceAppId(),command.tenantId(),command.deliveryId(),execution,true,true);
                    var call=attempt(binding,execution);
                    ledger.updateAttempt(call.dispatched(clock.instant()),call.phase());
                });
            }
            @Override public void responseReceived(int code) {
                transactions.executeWithoutResult(status -> {
                    var observedJob=lockJob(command.sourceAppId(),command.tenantId(),execution.jobId());
                    lockRoot(context,binding.requestId());
                    ledger.lockDelivery(context.appId(),context.tenantId(),command.deliveryId()).orElseThrow();
                    var call=attempt(binding,execution);
                    if (call.phase()==NotificationHttpPhase.DISPATCHED || call.phase()==NotificationHttpPhase.UNKNOWN) {
                        var returned=observedJob.status()==AsyncJobStatus.RUNNING && observedJob.attempts()==execution.physicalAttempt()
                                ?call.returned(code,clock.instant()):call.returnedAfterStop(code,clock.instant());
                        ledger.updateAttempt(returned,call.phase());
                    }
                });
            }
        };
        return new HttpCallbackMessageChannelPort.Invocation(new HttpCallContext(context,execution.executionReference()),binding.profileId(),binding.callbackPath(),body,execution.deadline(),lifecycle);
    }

    /** App credential owner policy calls this before opening material and again at dispatch admission. */
    public void authorizeCredential(SecurityContext context,AsyncJob submitted,Long profileId) {
        transactions.executeWithoutResult(status -> {
            var job=lockJob(context.appId(),context.tenantId(),submitted.jobId()); requireRunning(job,submitted.attempts());
            Long deliveryId=deliveryId(job); var found=delivery(context,deliveryId); lockRoot(context,found.requestId());
            var binding=ledger.lockDelivery(context.appId(),context.tenantId(),deliveryId).orElseThrow(); requireCurrent(binding,job);
            if (!binding.profileId().equals(profileId)) throw denied("HTTP_CREDENTIAL_OWNER_MISMATCH");
            var call=ledger.attempts(context.appId(),context.tenantId(),binding.id()).stream()
                    .filter(a -> a.generation()==binding.generation() && a.jobId().equals(job.jobId()) && a.physicalAttempt()==job.attempts())
                    .findFirst().orElseThrow();
            authorize(context.appId(),context.tenantId(),deliveryId,execution(call),true);
        });
    }

    private SecurityContext authorize(Long appId,Long tenantId,Long deliveryId,NotificationDeliveryExecution execution,boolean prepared) {
        return authorize(appId,tenantId,deliveryId,execution,prepared,false);
    }
    private SecurityContext authorize(Long appId,Long tenantId,Long deliveryId,NotificationDeliveryExecution execution,boolean prepared,boolean lockTargets) {
        var job=lockJob(appId,tenantId,execution.jobId()); requireRunning(job,execution.physicalAttempt());
        if (!deliveryId(job).equals(deliveryId)) throw denied("HTTP_JOB_OWNER_MISMATCH");
        var context=restore(job); var found=delivery(context,deliveryId); lockRoot(context,found.requestId());
        found=delivery(context,deliveryId);
        var binding=ledger.lockDelivery(appId,tenantId,deliveryId).orElseThrow(); requireCurrent(binding,job);
        var call=attempt(binding,execution);
        if (prepared && call.phase()!=NotificationHttpPhase.PREPARED || found.status()!=MessageDeliveryStatus.SENDING
                || !found.versionNo().equals(execution.deliveryVersion()) || !clock.instant().isBefore(execution.deadline())
                || !clock.instant().isBefore(binding.generationDeadline()) || job.timeoutAt()!=null && !clock.instant().isBefore(job.timeoutAt())) throw denied("HTTP_EXECUTION_FENCED");
        var account=(lockTargets?notifications.findChannelAccountByIdForUpdate(appId,tenantId,binding.accountId())
                :notifications.findChannelAccountById(appId,tenantId,binding.accountId())).orElseThrow();
        if (account.status()!=MessageChannelAccountStatus.ENABLED || account.channel()!=MessageChannel.HTTP_CALLBACK
                || account.versionNo()!=binding.accountVersion() || !binding.profileId().equals(account.httpEndpointProfileId())
                || !binding.callbackPath().equals(account.callbackPath()) || !binding.accountId().equals(found.channelAccountId())
                || !binding.accountId().toString().equals(found.recipientId())) throw denied("HTTP_CONFIG_CHANGED");
        var profile=(lockTargets?profiles.findByIdForUpdate(appId,tenantId,binding.profileId()):profiles.findById(appId,tenantId,binding.profileId())).orElseThrow();
        if (profile.versionNo()!=binding.profileVersion() || !binding.targetDigest().equals(Sha256Digests.framed(profile.resolveTargetUri(binding.callbackPath()).toASCIIString()))) throw denied("HTTP_CONFIG_CHANGED");
        profile.validateTarget(binding.callbackPath(),"POST",NotificationHttpSubmissionService.headers(deliveryId));
        return context;
    }

    private record Scope(Long appId,Long tenantId) {
        Scope { ExecutionScope.APP.validate(tenantId,appId); }
        static Scope of(SecurityContext context) { return new Scope(context.appId(),context.tenantId()); }
    }
    private MessageDelivery publish(SecurityContext context,NotificationDeliveryExecution execution,Long deliveryId,SendMessageResult result,boolean stopped) {
        return publish(Scope.of(context),execution,deliveryId,result,stopped);
    }
    private MessageDelivery save(SecurityContext context,MessageDelivery current,MessageDelivery next) { return save(Scope.of(context),current,next); }
    private boolean cas(SecurityContext context,MessageDelivery current,MessageDelivery next) { return cas(Scope.of(context),current,next); }
    private MessageDelivery delivery(SecurityContext context,Long id) { return delivery(Scope.of(context),id); }
    private void lockRoot(SecurityContext context,Long requestId) { lockRoot(Scope.of(context),requestId); }

    private MessageDelivery publish(Scope context,NotificationDeliveryExecution execution,Long deliveryId,SendMessageResult result,boolean stopped) {
        var job=lockJob(context.appId(),context.tenantId(),execution.jobId());
        var current=delivery(context,deliveryId);lockRoot(context,current.requestId());
        current=delivery(context,deliveryId);
        var binding=ledger.lockDelivery(context.appId(),context.tenantId(),deliveryId).orElseThrow();
        if (!Objects.equals(binding.activeJobId(),execution.jobId()) || binding.generation()!=execution.generation()) return current;
        var call=attempt(binding,execution);
        boolean erasedClaim=binding.secret() && current.status()==MessageDeliveryStatus.SENDING
                && NotificationSecretCodec.isErased(current.channelPayloadSnapshot())
                && "NOTIFICATION_SECRET_EXPIRED".equals(current.providerErrorCode()) && current.versionNo()==call.deliveryVersion()+1;
        if (!active(current) || !current.versionNo().equals(call.deliveryVersion()) && !erasedClaim) return current;
        if (!stopped && job.status()!=AsyncJobStatus.RUNNING) {
            if (job.status()!=AsyncJobStatus.TIMEOUT && job.status()!=AsyncJobStatus.FAILED && job.status()!=AsyncJobStatus.CANCELLED) return current;
            stopped=true;
        }
        MessageDelivery next;
        if (call.phase()==NotificationHttpPhase.RETURNED) {
            boolean late=stopped && job.finishedAt()!=null && call.returnedAt().isAfter(job.finishedAt());
            next=late?current.markUnknown("HTTP_LATE_RETURN",clock.instant()):call.statusCode()>=200 && call.statusCode()<300
                    ? current.markSent(channel.providerCode(),binding.accountId(),null,call.statusCode().toString(),clock.instant())
                    : current.markFailedPermanently("HTTP_STATUS_"+call.statusCode(),"HTTP endpoint returned a non-success status",call.statusCode().toString(),clock.instant());
        } else if (call.phase()==NotificationHttpPhase.DISPATCHED || call.phase()==NotificationHttpPhase.UNKNOWN
                || result!=null && result.failureDisposition()==SendFailureDisposition.UNKNOWN) {
            next=current.markUnknown("HTTP_OUTCOME_UNKNOWN",clock.instant());
            if (call.phase()==NotificationHttpPhase.DISPATCHED) ledger.updateAttempt(call.terminated(clock.instant()),call.phase());
        } else if (call.phase()==NotificationHttpPhase.PREPARED || call.phase()==NotificationHttpPhase.NOT_SENT) {
            if (call.phase()==NotificationHttpPhase.PREPARED) ledger.updateAttempt(call.terminated(clock.instant()),call.phase());
            boolean retry=result!=null && result.failureDisposition()==SendFailureDisposition.RETRYABLE && !stopped
                    && clock.instant().isBefore(binding.generationDeadline());
            String code=result==null?"NOTIFICATION_JOB_STOPPED":result.errorCode();
            next=retry?current.markFailed(code,"HTTP request was not sent",null,clock.instant())
                    :current.markFailedPermanently(code,"HTTP request was not sent",null,clock.instant());
        } else return current;
        next=save(context,current,next);
        if (call.phase()==NotificationHttpPhase.RETURNED && next.status()!=MessageDeliveryStatus.UNKNOWN && next.versionNo()>current.versionNo()) ledger.updateAttempt(call.published(clock.instant()),call.phase());
        return next;
    }

    /** Used only by existing terminal hooks/unified reconciliation; never sends a request. */
    public void reconcile(Long appId,Long tenantId,Long deliveryId,Long expectedJobId) {
        var snapshot=ledger.findDelivery(appId,tenantId,deliveryId).orElse(null);
        if (snapshot==null || snapshot.activeJobId()==null || expectedJobId!=null && !expectedJobId.equals(snapshot.activeJobId())) return;
        transactions.executeWithoutResult(status -> {
            var job=lockJob(appId,tenantId,snapshot.activeJobId());
            if (job.status()!=AsyncJobStatus.FAILED && job.status()!=AsyncJobStatus.TIMEOUT && job.status()!=AsyncJobStatus.CANCELLED) return;
            var context=new Scope(job.sourceAppId(),job.tenantId());
            var found=delivery(context,deliveryId);lockRoot(context,found.requestId());
            var binding=ledger.lockDelivery(appId,tenantId,deliveryId).orElseThrow();requireCurrent(binding,job);
            var call=ledger.attempts(appId,tenantId,binding.id()).stream().filter(a -> a.generation()==binding.generation()).reduce((a,b)->b).orElse(null);
            if (call==null) { if(active(found)) save(context,found,found.markFailedPermanently("NOTIFICATION_JOB_STOPPED","HTTP request was not sent",null,clock.instant())); }
            else publish(context,execution(call),deliveryId,null,true);
        });
    }

    private MessageDelivery save(Scope context,MessageDelivery current,MessageDelivery next) {
        if (NotificationSecretCodec.isSecret(current.channelPayloadSnapshot())) {
            next=next.withoutSecretProviderDetails();
            next=next.status()==MessageDeliveryStatus.RETRYING && clock.instant().isBefore(NotificationSecretCodec.deadline(current.channelPayloadSnapshot()))
                    ?next.withSnapshots(null,"[REDACTED]",current.channelPayloadSnapshot())
                    :next.withSnapshots(null,"[REDACTED]",NotificationSecretCodec.ERASED);
        }
        if (!cas(context,current,next)) return delivery(context,current.id());
        var request=notifications.findRequestById(context.tenantId(),context.appId(),next.requestId()).orElseThrow();
        if (NotificationSecretCodec.isSecret(request.variableSnapshot())
                && notifications.findDeliveriesByRequestId(context.tenantId(),request.id()).stream().noneMatch(NotificationHttpExecutionService::active)) {
            notifications.saveRequest(request.withVariableSnapshot(NotificationSecretCodec.ERASED));
        }
        return next;
    }
    private boolean cas(Scope context,MessageDelivery old,MessageDelivery next) {
        return NotificationSecretCodec.isSecret(old.channelPayloadSnapshot())
                ?notifications.compareAndSetSecretDelivery(context.appId(),old.versionNo(),next)
                :notifications.compareAndSetDelivery(context.appId(),old.versionNo(),next);
    }
    private AsyncJob lockJob(Long appId,Long tenantId,Long jobId) {
        return jobs.findByIdForUpdate(tenantId,appId,jobId).orElseThrow(() -> denied("HTTP_JOB_REQUIRED"));
    }
    private SecurityContext restore(AsyncJob job) {
        var context=contexts.restore(job);
        if (context.authMethod()!=AuthenticationMethod.SYSTEM_EXECUTION || !Objects.equals(context.appId(),job.sourceAppId())
                || !Objects.equals(context.tenantId(),job.tenantId()) || !("async-job:"+job.jobId()).equals(context.executionReference())) throw denied("HTTP_SCOPE_REQUIRED");
        return context;
    }
    private MessageDelivery delivery(Scope context,Long id) {
        var value=notifications.findDeliveryById(context.tenantId(),id).orElseThrow();
        if (value.channel()!=MessageChannel.HTTP_CALLBACK || notifications.findRequestById(context.tenantId(),context.appId(),value.requestId()).isEmpty()) throw denied("HTTP_DELIVERY_REQUIRED");
        return value;
    }
    private void lockRoot(Scope context,Long requestId) {
        if (!notifications.lockRequestForDeliveryRecovery(context.tenantId(),context.appId(),requestId)) throw denied("HTTP_REQUEST_REQUIRED");
    }
    private NotificationHttpAttempt attempt(NotificationHttpDelivery binding,NotificationDeliveryExecution execution) {
        return ledger.attempts(binding.sourceAppId(),binding.tenantId(),binding.id()).stream()
                .filter(a -> a.jobId().equals(execution.jobId()) && a.physicalAttempt()==execution.physicalAttempt()
                        && a.generation()==execution.generation() && a.callToken().equals(execution.callToken()) && a.deliveryVersion()==execution.deliveryVersion()
                        && a.deadline().equals(execution.deadline())).findFirst().orElseThrow(() -> denied("HTTP_ATTEMPT_REQUIRED"));
    }
    private static NotificationDeliveryExecution execution(NotificationHttpAttempt a) {
        return new NotificationDeliveryExecution(a.jobId(),a.physicalAttempt(),a.generation(),a.deliveryVersion(),a.deadline(),"async-job:"+a.jobId(),a.callToken());
    }
    private static void requireCurrent(NotificationHttpDelivery binding,AsyncJob job) {
        if (!Objects.equals(binding.activeJobId(),job.jobId()) || !binding.sourceAppId().equals(job.sourceAppId()) || !binding.tenantId().equals(job.tenantId())
                || !("notification:delivery:"+binding.deliveryId()+":http:"+binding.generation()).equals(job.idempotencyKey()) || !binding.deliveryId().equals(deliveryId(job))) throw denied("HTTP_GENERATION_FENCED");
    }
    private static void requireRunning(AsyncJob job,int attempt) {
        deliveryId(job);
        if (job.status()!=AsyncJobStatus.RUNNING || job.attempts()!=attempt) throw denied("HTTP_JOB_NOT_RUNNING");
    }
    private static Long deliveryId(AsyncJob job) {
        if (job.executionScope()!=ExecutionScope.APP || job.sourceAppId()==null || job.tenantId()==null
                || !NotificationSendJobHandler.JOB_TYPE.equals(job.jobType()) || !"message_delivery".equals(job.bizType()) || job.payload().size()!=1) throw denied("HTTP_JOB_OWNER_INVALID");
        Long id=io.saasforge.common.json.LongValueContract.positiveString(job.payload().get("deliveryId"),"deliveryId");
        if (!id.toString().equals(job.bizId())) throw denied("HTTP_JOB_OWNER_INVALID");return id;
    }
    private static boolean active(MessageDelivery d) { return d.status()==MessageDeliveryStatus.PENDING || d.status()==MessageDeliveryStatus.SENDING || d.status()==MessageDeliveryStatus.RETRYING; }
    private static Instant min(Instant a,Instant b) { return b!=null && b.isBefore(a)?b:a; }
    private static SendMessageResult unknown() { return new SendMessageResult(false,null,null,"HTTP_OUTCOME_UNKNOWN",null,null,SendFailureDisposition.UNKNOWN); }
    private static HttpCallException denied(String code) { return new HttpCallException(code,HttpCallException.Outcome.NOT_SENT,null); }
}
