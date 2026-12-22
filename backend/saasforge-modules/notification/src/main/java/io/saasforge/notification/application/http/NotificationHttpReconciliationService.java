package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation.Decision;
import io.saasforge.notification.port.NotificationHttpReconciliationProofPort;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class NotificationHttpReconciliationService {
    private final NotificationRepository notifications;
    private final NotificationHttpRepository ledger;
    private final AsyncJobRepository jobs;
    private final NotificationHttpReconciliationProofPort proof;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final NotificationHttpSubmissionService submissions;
    public NotificationHttpReconciliationService(NotificationRepository notifications,NotificationHttpRepository ledger,
            AsyncJobRepository jobs,NotificationHttpReconciliationProofPort proof,Supplier<Long> ids,Clock clock,
            TransactionTemplate transactions,NotificationHttpSubmissionService submissions) {
        this.notifications=notifications;this.ledger=ledger;this.jobs=jobs;this.proof=proof;this.ids=ids;
        this.clock=clock;this.transactions=transactions;this.submissions=submissions;
    }
    public record Detail(NotificationHttpDelivery binding,List<NotificationHttpAttempt> attempts,
            List<NotificationHttpReconciliation> actions,boolean safeResumeAvailable) { }
    public Detail detail(SecurityContext context,Long deliveryId) {
        requireOwned(context,deliveryId);
        var binding=ledger.findDelivery(context.appId(),context.tenantId(),deliveryId).orElseThrow(() -> new io.saasforge.notification.application.NotificationException(
                io.saasforge.error.ErrorType.NOT_FOUND,"NOTIFICATION_HTTP_NOT_ACCEPTED","HTTP delivery has no accepted Job"));
        return new Detail(binding,ledger.attempts(context.appId(),context.tenantId(),binding.id()),
                ledger.actions(context.appId(),context.tenantId(),binding.id()),proof.available() && !binding.secret());
    }
    public Detail reconcile(ReconcileNotificationHttpCommand command) {
        var context=command.context();
        if (context==null || context.authMethod()!=AuthenticationMethod.BEARER || context.sessionId()==null
                || context.actor().actorType()!=PrincipalType.SYS_USER || context.actor().actorId()==null
                || !context.hasPermission("notification:message:reconcile")) throw denied("NOTIFICATION_HTTP_RECONCILE_FORBIDDEN");
        return transactions.execute(status -> {
            var snapshot=ledger.findDelivery(context.appId(),context.tenantId(),command.deliveryId()).orElseThrow();
            var job=jobs.findByIdForUpdate(context.tenantId(),context.appId(),snapshot.activeJobId()).orElseThrow();
            var current=requireOwned(context,command.deliveryId());
            if (!notifications.lockRequestForDeliveryRecovery(context.tenantId(),context.appId(),current.requestId())) throw denied("NOTIFICATION_HTTP_SCOPE_REQUIRED");
            current=requireOwned(context,command.deliveryId());
            var binding=ledger.lockDelivery(context.appId(),context.tenantId(),command.deliveryId()).orElseThrow();
            if (!Objects.equals(binding.activeJobId(),job.jobId())) throw denied("NOTIFICATION_HTTP_GENERATION_CHANGED");
            var existing=ledger.findAction(context.appId(),context.tenantId(),binding.id(),command.actionKey());
            if (existing.isPresent()) {
                var action=existing.orElseThrow();
                if (action.decision()!=command.decision() || action.expectedVersion()!=command.expectedVersion()
                        || !action.evidenceReference().equals(command.evidenceReference()) || !action.actorId().equals(context.actor().actorId())) throw denied("NOTIFICATION_HTTP_ACTION_CONFLICT");
                return detail(context,command.deliveryId());
            }
            if (binding.versionNo()!=command.expectedVersion()) throw denied("NOTIFICATION_HTTP_VERSION_CONFLICT");
            if (current.status()!=MessageDeliveryStatus.UNKNOWN) throw denied("NOTIFICATION_HTTP_NOT_UNKNOWN");
            var original=ledger.attempts(context.appId(),context.tenantId(),binding.id()).stream()
                    .filter(a -> a.generation()==binding.generation() && (a.phase()==NotificationHttpPhase.UNKNOWN || a.phase()==NotificationHttpPhase.RETURNED))
                    .reduce((a,b)->b).orElseThrow(() -> denied("NOTIFICATION_HTTP_UNKNOWN_FACT_REQUIRED"));
            NotificationHttpDelivery next=binding.bindJob(binding.activeJobId());
            MessageDelivery delivery=current;
            if (command.decision()==Decision.CONFIRM_ACCEPTED) {
                delivery=current.markSent("http-callback",binding.accountId(),null,"RECONCILED_ACCEPTED",clock.instant());
            } else if (command.decision()==Decision.ABANDON) {
                delivery=current.markHttpAbandoned(clock.instant());
            } else if (command.decision()==Decision.RESUME_NOT_ACCEPTED) {
                if (binding.secret() || !proof.available() || submissions==null || job.status()==AsyncJobStatus.RUNNING) throw denied("NOTIFICATION_HTTP_RESUME_UNPROVEN");
                var verified=proof.verify(context,binding,original,command.evidenceReference()).orElseThrow(() -> denied("NOTIFICATION_HTTP_RESUME_UNPROVEN"));
                if (!verified.originalExecutionEnded() || !binding.idempotencyKey().equals(verified.idempotencyKey()) || !original.callToken().equals(verified.callToken())) throw denied("NOTIFICATION_HTTP_RESUME_UNPROVEN");
                delivery=current.resumeHttp(clock.instant());
                if (!notifications.compareAndSetDelivery(context.appId(),current.versionNo(),delivery)) throw denied("NOTIFICATION_HTTP_VERSION_CONFLICT");
                next=submissions.resume(context,binding,job);
            } else if (command.decision()!=Decision.CONTINUE_UNKNOWN) throw denied("NOTIFICATION_HTTP_ACTION_INVALID");
            var action=new NotificationHttpReconciliation(ids.get(),context.appId(),context.tenantId(),binding.id(),original.id(),command.actionKey(),
                    command.decision(),command.evidenceReference(),context.actor().actorId(),clock.instant(),command.expectedVersion(),binding.generation(),binding.activeJobId(),
                    binding.generationDeadline(),command.decision()==Decision.RESUME_NOT_ACCEPTED?next.generation():null,
                    command.decision()==Decision.RESUME_NOT_ACCEPTED?next.activeJobId():null,command.decision()==Decision.RESUME_NOT_ACCEPTED?next.generationDeadline():null);
            if (command.decision()!=Decision.RESUME_NOT_ACCEPTED) {
                if (!delivery.equals(current) && !notifications.compareAndSetDelivery(context.appId(),current.versionNo(),delivery)) throw denied("NOTIFICATION_HTTP_VERSION_CONFLICT");
                ledger.updateDelivery(next,binding.versionNo());
            }
            ledger.insertAction(action);
            return detail(context,command.deliveryId());
        });
    }
    private MessageDelivery requireOwned(SecurityContext context,Long deliveryId) {
        var delivery=notifications.findDeliveryById(context.tenantId(),deliveryId).orElseThrow();
        if (delivery.channel()!=MessageChannel.HTTP_CALLBACK || notifications.findRequestById(context.tenantId(),context.appId(),delivery.requestId()).isEmpty()) throw denied("NOTIFICATION_HTTP_SCOPE_REQUIRED");
        return delivery;
    }
    private static io.saasforge.notification.application.NotificationException denied(String code) {
        var type=code.contains("FORBIDDEN") || code.contains("SCOPE")?io.saasforge.error.ErrorType.FORBIDDEN
                :code.contains("VERSION") || code.contains("CONFLICT") || code.contains("GENERATION")?io.saasforge.error.ErrorType.CONFLICT
                :io.saasforge.error.ErrorType.BAD_REQUEST;
        return new io.saasforge.notification.application.NotificationException(type,code,code);
    }
}
