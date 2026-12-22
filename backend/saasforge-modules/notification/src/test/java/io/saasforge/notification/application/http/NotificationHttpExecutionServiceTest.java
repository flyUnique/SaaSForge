package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.PreparedHttpAuthentication;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationHttpExecutionServiceTest {
    @Test void acceptedResponsePublishesSentAndCannotDispatchTwice() {
        var f=new NotificationHttpSubmissionServiceTest(); var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null); job.markRunning(f.NOW);
        var sent=new AtomicInteger();
        var owner=owner(f,submit,sent,202,false);
        assertThat(owner.handle(job).succeeded()).isTrue();
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(f.ledger.calls).singleElement().satisfies(call -> assertThat(call.phase()).isEqualTo(NotificationHttpPhase.PUBLISHED));
        owner.handle(job); assertThat(sent.get()).isEqualTo(1);
    }
    @Test void dispatchedTransportFailureIsUnknownAndPermanentlyStopsAutomaticReplay() {
        var f=new NotificationHttpSubmissionServiceTest(); var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null); job.markRunning(f.NOW);
        var sent=new AtomicInteger(); var owner=owner(f,submit,sent,0,true);
        assertThat(owner.handle(job).retryable()).isFalse();
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        owner.handle(job); assertThat(sent.get()).isEqualTo(1);
        assertThat(f.ledger.calls.getFirst().phase()).isEqualTo(NotificationHttpPhase.UNKNOWN);
    }
    @Test void knownServerFailureDoesNotRetryAndReturnedCrashOnlyPublishesLocally() {
        var f=new NotificationHttpSubmissionServiceTest(); var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null); job.markRunning(f.NOW);
        var sent=new AtomicInteger(); var owner=owner(f,submit,sent,503,false);
        assertThat(owner.handle(job).retryable()).isFalse();
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.FAILED);
        owner.handle(job); assertThat(sent.get()).isEqualTo(1);
    }
    @Test void recoveredReturnedAttemptNeverTouchesNetwork() {
        var f=new NotificationHttpSubmissionServiceTest(); var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null); job.markRunning(f.NOW);
        var sending=f.delivery().markSending(f.NOW); f.notifications.saveDelivery(sending);
        f.ledger.insertAttempt(NotificationHttpAttempt.prepare(70L,11L,7L,60L,1,99L,1,"returned-call",sending.versionNo(),f.NOW.plusSeconds(30),f.NOW)
                .dispatched(f.NOW).returned(200,f.NOW));
        var sent=new AtomicInteger(); var owner=owner(f,submit,sent,0,true);
        assertThat(owner.handle(job).succeeded()).isTrue();
        assertThat(sent.get()).isZero();
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.SENT);
    }
    @Test void stoppedDispatchedCallBecomesUnknownEvenWhenIamScopeHasBeenDisabled() {
        var f=new NotificationHttpSubmissionServiceTest(); var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null);job.markRunning(f.NOW);
        var sending=f.delivery().markSending(f.NOW);f.notifications.saveDelivery(sending);
        f.ledger.insertAttempt(NotificationHttpAttempt.prepare(70L,11L,7L,60L,1,99L,1,"stopped-call",sending.versionNo(),f.NOW.plusSeconds(30),f.NOW).dispatched(f.NOW));
        job.markRunningTimedOut("stopped",f.NOW.plusSeconds(31));
        var http=org.mockito.Mockito.mock(HttpInvocationService.class);
        var owner=new NotificationHttpExecutionService(f.notifications,f.ledger,f.jobs,f.profiles,submit,http,
                ignored -> { throw new IllegalStateException("tenant disabled"); },NotificationSecretCodec.unavailable(),()->101L,
                Clock.fixed(f.NOW.plusSeconds(40),ZoneOffset.UTC),f.tx);
        owner.reconcile(11L,7L,30L,99L);
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(f.ledger.calls.getFirst().phase()).isEqualTo(NotificationHttpPhase.UNKNOWN);
    }

    @Test void originalGenerationDeadlineWinsEvenIfAsyncJobDeadlineMovesForward() {
        var f=new NotificationHttpSubmissionServiceTest();var submit=f.service(AsyncJobTriggerMode.THREAD);
        var original=submit.accept(f.context,f.delivery(),null);original.markRunning(f.NOW);
        var shifted=org.mockito.Mockito.spy(original);
        org.mockito.Mockito.when(shifted.timeoutAt()).thenReturn(f.NOW.plusSeconds(600));
        f.saved.clear();f.saved.add(shifted);
        var sent=new AtomicInteger();
        var owner=ownerAt(f,submit,sent,200,false,NotificationSecretCodec.unavailable(),f.NOW.plusSeconds(301));
        assertThat(owner.handle(shifted).retryable()).isFalse();
        assertThat(sent.get()).isZero();
        assertThat(f.ledger.binding.generationDeadline()).isEqualTo(f.NOW.plusSeconds(300));
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.FAILED);
    }

    @Test void secretUnknownErasesBothRecoverableSnapshotsAndCannotReopenTheOriginalBody() {
        var f=new NotificationHttpSubmissionServiceTest();
        var codec=new NotificationSecretCodec(new io.saasforge.security.crypto.AesGcmCredentialCipher(Map.of("test",new byte[32]),"test",new java.security.SecureRandom()));
        var submit=f.service(AsyncJobTriggerMode.THREAD,codec);
        var protectedDelivery=f.delivery().withSnapshots(null,"[REDACTED]",codec.seal(7L,11L,30L,f.NOW.plusSeconds(120),
                "{\"subject\":null,\"body\":\"synthetic-secret-code\",\"payload\":\"{}\"}"));
        f.notifications.saveDelivery(protectedDelivery);
        var request=f.notifications.findRequestById(7L,11L,20L).orElseThrow();
        f.notifications.saveRequest(request.withVariableSnapshot(codec.seal(7L,11L,20L,f.NOW.plusSeconds(120),"{}")));
        var job=submit.accept(f.context,protectedDelivery,null);job.markRunning(f.NOW);
        String candidate="{\"schemaVersion\":\"1\",\"deliveryId\":\"30\",\"templateCode\":\"notice\",\"occurredAt\":\"2026-11-07T01:00:00Z\",\"message\":{\"title\":null,\"content\":\"synthetic-secret-code\",\"format\":\"PLAIN_TEXT\"}}";
        assertThat(f.ledger.binding.bodyDigest()).isNotEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(candidate.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var sent=new AtomicInteger();var owner=ownerAt(f,submit,sent,0,true,codec,f.NOW);
        owner.handle(job);
        var terminal=f.notifications.findDeliveryById(7L,30L).orElseThrow();
        assertThat(terminal.status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(NotificationSecretCodec.isErased(terminal.channelPayloadSnapshot())).isTrue();
        assertThat(NotificationSecretCodec.isErased(f.notifications.findRequestById(7L,11L,20L).orElseThrow().variableSnapshot())).isTrue();
        owner.handle(job);assertThat(sent.get()).isEqualTo(1);
    }

    @Test void lateReturnedFactAfterTerminalJobConvergesToUnknownInsteadOfRemainingSending() {
        var f=new NotificationHttpSubmissionServiceTest();var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null);job.markRunning(f.NOW);
        var sending=f.delivery().markSending(f.NOW);f.notifications.saveDelivery(sending);
        f.ledger.insertAttempt(NotificationHttpAttempt.prepare(70L,11L,7L,60L,1,99L,1,"late-call",sending.versionNo(),f.NOW.plusSeconds(30),f.NOW)
                .dispatched(f.NOW).returned(200,f.NOW.plusSeconds(40)));
        job.markRunningTimedOut("stopped",f.NOW.plusSeconds(31));
        var sent=new AtomicInteger();var owner=ownerAt(f,submit,sent,0,true,NotificationSecretCodec.unavailable(),f.NOW.plusSeconds(41));
        owner.reconcile(11L,7L,30L,99L);
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(f.ledger.calls.getFirst().statusCode()).isEqualTo(200);
        assertThat(sent.get()).isZero();
    }

    @Test void expiryErasureCannotStrandDispatchedOrReturnedSecretFacts() {
        for (boolean returned:List.of(false,true)) {
            var f=new NotificationHttpSubmissionServiceTest();
            var codec=new NotificationSecretCodec(new io.saasforge.security.crypto.AesGcmCredentialCipher(Map.of("test",new byte[32]),"test",new java.security.SecureRandom()));
            var submit=f.service(AsyncJobTriggerMode.THREAD,codec);
            var protectedDelivery=f.delivery().withSnapshots(null,"[REDACTED]",codec.seal(7L,11L,30L,f.NOW.plusSeconds(120),"{\"subject\":null,\"body\":\"synthetic-secret-code\",\"payload\":\"{}\"}"));
            f.notifications.saveDelivery(protectedDelivery);
            var job=submit.accept(f.context,protectedDelivery,null);job.markRunning(f.NOW);
            var sending=protectedDelivery.markSending(f.NOW);
            f.notifications.saveDelivery(io.saasforge.notification.testsupport.HttpNotificationFixtures.erasedByCleanup(sending));
            var call=NotificationHttpAttempt.prepare(70L,11L,7L,60L,1,99L,1,"expiry-call",sending.versionNo(),f.NOW.plusSeconds(120),f.NOW).dispatched(f.NOW);
            if (returned) call=call.returned(202,f.NOW.plusSeconds(119));
            f.ledger.insertAttempt(call);
            var sent=new AtomicInteger();var owner=ownerAt(f,submit,sent,0,true,codec,f.NOW.plusSeconds(121));
            owner.handle(job);
            var result=f.notifications.findDeliveryById(7L,30L).orElseThrow();
            assertThat(result.status()).isEqualTo(returned?MessageDeliveryStatus.SENT:MessageDeliveryStatus.UNKNOWN);
            assertThat(NotificationSecretCodec.isErased(result.channelPayloadSnapshot())).isTrue();
            assertThat(sent.get()).isZero();
        }
    }

    @Test void timeoutCommittedBeforeResponseObservationIsUnknownEvenWithTheSameTimestamp() {
        var f=new NotificationHttpSubmissionServiceTest();var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null);job.markRunning(f.NOW);
        var http=new HttpInvocationService(f.profiles,(c,p,u,d)->PreparedHttpAuthentication.empty(),
                (h,t)->List.of(InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34})),wire -> {
                    job.markRunningTimedOut("deadline committed",f.NOW);
                    return new HttpCallResponse(200,Map.of(),new byte[0],0);
                },f.clock);
        var owner=new NotificationHttpExecutionService(f.notifications,f.ledger,f.jobs,f.profiles,submit,http,
                j -> SecurityContext.systemExecution(f.context.tenantContext(),f.context.appContext(),"trace","async-job:"+j.jobId()),
                NotificationSecretCodec.unavailable(),()->101L,f.clock,f.tx);
        owner.handle(job);
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(f.ledger.calls.getFirst().phase()).isEqualTo(NotificationHttpPhase.UNKNOWN);
        assertThat(f.ledger.calls.getFirst().statusCode()).isEqualTo(200);
    }

    @Test void finalTargetFenceSeesAProfileRevokedAfterInitialPreparation() {
        var f=new NotificationHttpSubmissionServiceTest();var submit=f.service(AsyncJobTriggerMode.THREAD);
        var job=submit.accept(f.context,f.delivery(),null);job.markRunning(f.NOW);
        var disabled=io.saasforge.httpclient.core.model.HttpEndpointProfile.create(50L,11L,7L,"notify","Notify",java.net.URI.create("https://example.com/base"),
                List.of("/*"),java.util.Set.of("POST"),java.util.Set.of("Content-Type","Idempotency-Key","X-Request-Id"),false,
                io.saasforge.httpclient.core.model.HttpAuthType.NONE,null,java.time.Duration.ofSeconds(10),f.NOW,100L);
        disabled.disable(f.NOW,100L);
        org.mockito.Mockito.when(f.profiles.findByIdForUpdate(11L,7L,50L)).thenReturn(java.util.Optional.of(disabled));
        var sent=new AtomicInteger();owner(f,submit,sent,200,false).handle(job);
        assertThat(sent.get()).isZero();
        assertThat(f.notifications.findDeliveryById(7L,30L).orElseThrow().status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(f.ledger.calls.getFirst().phase()).isEqualTo(NotificationHttpPhase.NOT_SENT);
    }

    private NotificationHttpExecutionService owner(NotificationHttpSubmissionServiceTest f,NotificationHttpSubmissionService submit,
            AtomicInteger sent,int status,boolean uncertain) {
        return ownerAt(f,submit,sent,status,uncertain,NotificationSecretCodec.unavailable(),f.NOW);
    }
    NotificationHttpExecutionService ownerAt(NotificationHttpSubmissionServiceTest f,NotificationHttpSubmissionService submit,
            AtomicInteger sent,int status,boolean uncertain,NotificationSecretCodec codec,java.time.Instant at) {
        var http=new HttpInvocationService(f.profiles,(c,p,u,d)->PreparedHttpAuthentication.empty(),
                (h,t)->List.of(InetAddress.getByAddress(new byte[]{93,(byte)184,(byte)216,34})),wire -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    assertThat(f.ledger.calls.getFirst().phase()).isEqualTo(NotificationHttpPhase.DISPATCHED);
                    assertThat(wire.headers()).containsEntry("Idempotency-Key","notification:30");
                    sent.incrementAndGet();
                    if(uncertain) throw new HttpCallException("HTTP_OUTCOME_UNKNOWN",HttpCallException.Outcome.OUTCOME_UNKNOWN,null);
                    return new HttpCallResponse(status,Map.of(),new byte[0],0);
                },Clock.fixed(at,ZoneOffset.UTC));
        return new NotificationHttpExecutionService(f.notifications,f.ledger,f.jobs,f.profiles,submit,http,
                job -> SecurityContext.systemExecution(f.context.tenantContext(),f.context.appContext(),"trace","async-job:"+job.jobId()),
                codec,new java.util.concurrent.atomic.AtomicLong(100)::incrementAndGet,
                Clock.fixed(at,ZoneOffset.UTC),f.tx);
    }
}
