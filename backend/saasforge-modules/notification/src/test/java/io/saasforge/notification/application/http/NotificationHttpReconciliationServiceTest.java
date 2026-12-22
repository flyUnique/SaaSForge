package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation.Decision;
import io.saasforge.notification.port.NotificationHttpReconciliationProofPort;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationHttpReconciliationServiceTest {
    @Test void acceptanceIsLocalIdempotentAndPreservesOriginalUnknownFact() {
        var f=fixture(); var service=service(f); var user=user(f);
        service.reconcile(new ReconcileNotificationHttpCommand(user,30L,1L,"accept-action-1",Decision.CONFIRM_ACCEPTED,"ticket:notification:30:call-1"));
        service.reconcile(new ReconcileNotificationHttpCommand(user,30L,1L,"accept-action-1",Decision.CONFIRM_ACCEPTED,"ticket:notification:30:call-1"));
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(f.ledger.decisions).hasSize(1);
        assertThat(f.ledger.calls.getFirst().phase().name()).isEqualTo("UNKNOWN");
        assertThat(f.saved).hasSize(1);
    }
    @Test void freeformEvidenceCannotAuthorizeReplayOrBypassScopeVersionAndPermission() {
        var f=fixture();var service=service(f);var user=user(f);
        assertThatThrownBy(() -> service.reconcile(new ReconcileNotificationHttpCommand(user,30L,1L,"resume-action-1",Decision.RESUME_NOT_ACCEPTED,"operator-checked")))
                .hasMessageContaining("NOTIFICATION_HTTP_RESUME_UNPROVEN");
        assertThatThrownBy(() -> service.reconcile(new ReconcileNotificationHttpCommand(user,30L,0L,"accept-action-2",Decision.CONFIRM_ACCEPTED,"ticket:30")))
                .hasMessageContaining("VERSION");
        assertThatThrownBy(() -> service.reconcile(new ReconcileNotificationHttpCommand(f.context,30L,1L,"accept-action-3",Decision.CONFIRM_ACCEPTED,"ticket:30")))
                .hasMessageContaining("RECONCILE_FORBIDDEN");
        assertThat(f.ledger.decisions).isEmpty();assertThat(f.saved).hasSize(1);
    }
    @Test void verifiedOrdinaryResumeCreatesOneNewGenerationAndOldHookCannotCloseIt() {
        var f=fixture();f.clock.current=f.NOW.plusSeconds(40);
        var proof=new NotificationHttpReconciliationProofPort() {
            public boolean available() { return true; }
            public java.util.Optional<Proof> verify(SecurityContext user,io.saasforge.notification.domain.http.NotificationHttpDelivery binding,
                    NotificationHttpAttempt call,String evidence) { return java.util.Optional.of(new Proof(binding.idempotencyKey(),call.callToken(),true)); }
        };
        var owner=new NotificationHttpReconciliationService(f.notifications,f.ledger,f.jobs,proof,()->201L,f.clock,f.tx,f.lastSubmissions);
        var command=new ReconcileNotificationHttpCommand(user(f),30L,1L,"verified-resume-1",Decision.RESUME_NOT_ACCEPTED,"provider-query:notification:30:call-1");
        owner.reconcile(command);owner.reconcile(command);
        assertThat(f.saved).hasSize(2);
        assertThat(f.ledger.binding.generation()).isEqualTo(2);
        assertThat(f.ledger.binding.activeJobId()).isEqualTo(100L);
        assertThat(f.ledger.binding.generationDeadline()).isEqualTo(f.NOW.plusSeconds(340));
        assertThat(f.ledger.calls.getFirst().phase().name()).isEqualTo("UNKNOWN");
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var execution=new NotificationHttpExecutionServiceTest().ownerAt(f,f.lastSubmissions,calls,200,false,
                io.saasforge.notification.application.NotificationSecretCodec.unavailable(),f.clock.current);
        execution.reconcile(11L,7L,30L,99L);
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.PENDING);
        assertThat(calls.get()).isZero();
        assertThat(f.ledger.decisions).singleElement().satisfies(a -> {
            assertThat(a.oldJobId()).isEqualTo(99L);assertThat(a.newJobId()).isEqualTo(100L);
            assertThat(a.newDeadline()).isEqualTo(f.NOW.plusSeconds(340));
        });
    }

    private NotificationHttpSubmissionServiceTest fixture() {
        var f=new NotificationHttpSubmissionServiceTest();var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null);job.markRunning(f.NOW);
        var sending=f.delivery().markSending(f.NOW);
        f.notifications.saveDelivery(sending.markUnknown("HTTP_OUTCOME_UNKNOWN",f.NOW));
        f.ledger.insertAttempt(NotificationHttpAttempt.prepare(70L,11L,7L,60L,1,99L,1,"call-1",sending.versionNo(),f.NOW.plusSeconds(30),f.NOW)
                .dispatched(f.NOW).terminated(f.NOW));
        job.markRunningTimedOut("stopped",f.NOW.plusSeconds(31));
        return f;
    }
    private NotificationHttpReconciliationService service(NotificationHttpSubmissionServiceTest f) {
        return new NotificationHttpReconciliationService(f.notifications,f.ledger,f.jobs,
                NotificationHttpReconciliationProofPort.unavailable(),new java.util.concurrent.atomic.AtomicLong(200)::incrementAndGet,
                Clock.fixed(f.NOW.plusSeconds(40),ZoneOffset.UTC),f.tx,null);
    }
    private SecurityContext user(NotificationHttpSubmissionServiceTest f) {
        return new SecurityContext(f.context.tenantContext(),f.context.appContext(),
                new SecurityActor(PrincipalType.SYS_USER,100L,"admin","INTERNAL"),Set.of(),Set.of("notification:message:reconcile"),List.of(),"trace").withSessionId(999L);
    }
}
