package io.saasforge.notification.application.http;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryProperties;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.testsupport.HttpNotificationFixtures;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class NotificationHttpSubmissionServiceTest {
    static final Instant NOW = Instant.parse("2026-11-07T01:00:00Z");
    static final class MutableClock extends Clock {
        Instant current=NOW;
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
    final MutableClock clock=new MutableClock();
    NotificationHttpSubmissionService lastSubmissions;
    final io.saasforge.notification.port.NotificationDeliveryRouting routing = mock(io.saasforge.notification.port.NotificationDeliveryRouting.class);
    final java.util.concurrent.atomic.AtomicLong jobIds=new java.util.concurrent.atomic.AtomicLong(98L);
    final InMemoryNotificationRepository notifications = new InMemoryNotificationRepository();
    final HttpNotificationFixtures.Ledger ledger = new HttpNotificationFixtures.Ledger();
    final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    final HttpEndpointProfileRepository profiles = mock(HttpEndpointProfileRepository.class);
    final TransactionTemplate tx = new TransactionTemplate(new HttpNotificationFixtures.Transactions());
    final List<AsyncJob> triggered = new ArrayList<>();
    final List<AsyncJob> saved = new ArrayList<>();
    final SecurityContext context = SecurityContext.systemExecution(new TenantContext(7L,"tenant","BUSINESS","Tenant",1L),
            new AppContext(11L,"app","App",1L),"trace","event:fixture");

    NotificationHttpSubmissionService service(AsyncJobTriggerMode mode) { return service(mode,NotificationSecretCodec.unavailable()); }
    NotificationHttpSubmissionService service(AsyncJobTriggerMode mode,NotificationSecretCodec codec) {
        var props = new NotificationDeliveryProperties();
        when(routing.resolve(any(), org.mockito.ArgumentMatchers.nullable(String.class))).thenReturn(mode);
        when(jobs.findByIdempotencyKey(any(),any(),any(),any())).thenAnswer(call -> saved.stream().filter(j -> j.idempotencyKey().equals(call.getArgument(3))).findFirst());
        org.mockito.Mockito.doAnswer(call -> { saved.add(call.getArgument(0)); return null; }).when(jobs).insert(any());
        var trigger = new AsyncJobTrigger() {
            public boolean supports(AsyncJobTriggerMode selected) { return selected==AsyncJobTriggerMode.THREAD || selected==AsyncJobTriggerMode.MQ; }
            public void trigger(AsyncJob job) {
                if (job.triggerMode()==AsyncJobTriggerMode.MQ) {
                    // Real MQ adapter records its Outbox in the admission transaction and defers Broker I/O.
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                            new org.springframework.transaction.support.TransactionSynchronization() {
                                @Override public void afterCommit() { assertThat(ledger.binding.activeJobId()).isEqualTo(job.jobId()); triggered.add(job); }
                            });
                } else { assertThat(ledger.binding.activeJobId()).isEqualTo(job.jobId()); triggered.add(job); }
            }
        };
        var jobService = new AsyncJobService(jobs,jobIds::incrementAndGet,clock,new SpringTransactionAwareAsyncJobTrigger(trigger));
        when(jobs.findById(org.mockito.ArgumentMatchers.eq(7L),org.mockito.ArgumentMatchers.eq(11L),org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> saved.stream().filter(j -> j.jobId().equals(call.getArgument(2))).findFirst());
        when(jobs.findByIdForUpdate(org.mockito.ArgumentMatchers.eq(7L),org.mockito.ArgumentMatchers.eq(11L),org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> saved.stream().filter(j -> j.jobId().equals(call.getArgument(2))).findFirst());
        var profile = HttpEndpointProfile.create(50L,11L,7L,"notify","Notify",URI.create("https://example.com/base"),List.of("/*"),
                Set.of("POST"),Set.of("Content-Type","Idempotency-Key","X-Request-Id"),false,HttpAuthType.NONE,null,Duration.ofSeconds(10),NOW,100L);
        when(profiles.findById(11L,7L,50L)).thenReturn(Optional.of(profile));
        when(profiles.findByIdForUpdate(11L,7L,50L)).thenReturn(Optional.of(profile));
        notifications.saveChannelAccount(new MessageChannelAccount(40L,11L,7L,MessageChannel.HTTP_CALLBACK,"http-callback","Notify",null,null,0,
                MessageChannelAccountStatus.ENABLED,"{}",null,null,null,null,null,NOW,NOW,0L,50L,"/notify",100L,100L));
        notifications.saveRequest(MessageRequest.create(20L,7L,11L,MessageRequestSource.MANUAL,null,null,null,MessageType.OPERATIONS,
                "fixture","1","fixture-request","{}",null,"trace","SYSTEM",null,"event:fixture",NOW));
        notifications.saveDelivery(delivery());
        lastSubmissions=new NotificationHttpSubmissionService(notifications,ledger,profiles,jobService,jobs,props,codec,()->60L,clock,tx,routing);
        return lastSubmissions;
    }
    MessageDelivery delivery() {
        return MessageDelivery.pending(30L,7L,20L,MessageChannel.HTTP_CALLBACK,10L,"notice",1,
                io.saasforge.notification.domain.MessageContentFormat.PLAIN_TEXT,RecipientType.HTTP_CALLBACK_TARGET,"40",null,null,false,
                null,"hello","{}",40L,0,NOW);
    }
    @Test void submissionBindsOneJobBeforeAfterCommitTriggerAndKeepsFixedDeadline() {
        var service=service(AsyncJobTriggerMode.THREAD);
        tx.executeWithoutResult(status -> {
            service.accept(context,delivery(),null);
            assertThat(triggered).isEmpty();
            assertThat(ledger.binding.generationDeadline()).isEqualTo(NOW.plusSeconds(300));
        });
        assertThat(triggered).hasSize(1);
        assertThat(triggered.getFirst().payload()).isEqualTo(Map.of("deliveryId","30"));
        assertThat(triggered.getFirst().idempotencyKey()).isEqualTo("notification:delivery:30:http:1");
        assertThat(triggered.getFirst().retryOnTimeout()).isFalse();
        tx.executeWithoutResult(status -> service.accept(context,delivery(),null));
        assertThat(saved).hasSize(1); assertThat(triggered).hasSize(1);
    }
    @Test void rollbackNeverTriggersAndMqSelectionRemainsExplicit() {
        var service=service(AsyncJobTriggerMode.THREAD);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> { service.accept(context,delivery(),null); throw new IllegalStateException("rollback"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(triggered).isEmpty();
    }
    @Test void automaticDefaultTargetSelectsMqAndReplayKeepsTheAcceptedModeAfterDefaultChanges() {
        var service = service(AsyncJobTriggerMode.MQ);
        tx.executeWithoutResult(status -> service.accept(context, delivery(), null));
        assertThat(saved).singleElement().satisfies(job -> {
            assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
            assertThat(job.triggerReference()).isNull();
            assertThat(job.retryOnTimeout()).isFalse();
            assertThat(job.maxAttempts()).isEqualTo(3);
        });
        when(routing.resolve(any(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenThrow(new IllegalStateException("disabled configured default"));
        tx.executeWithoutResult(status -> service.accept(context, delivery(), null));
        assertThat(saved).hasSize(1);
        assertThat(triggered).hasSize(1);
    }

    @Test void unavailableDefaultRejectsBeforeAnyHttpBindingOrJobIsWritten() {
        var service = service(AsyncJobTriggerMode.THREAD);
        when(routing.resolve(any(), org.mockito.ArgumentMatchers.nullable(String.class)))
                .thenThrow(new IllegalStateException("disabled configured default"));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> service.accept(context, delivery(), null)))
                .hasMessageContaining("disabled configured default");
        assertThat(ledger.binding).isNull();
        assertThat(saved).isEmpty();
        assertThat(triggered).isEmpty();
    }

    @Test void mqSubmissionPreservesFixedTarget() {
        var service=service(AsyncJobTriggerMode.MQ);
        tx.executeWithoutResult(status -> service.accept(context,delivery(),"cluster-a"));
        assertThat(saved.getFirst().triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
        assertThat(saved.getFirst().triggerReference()).isEqualTo("cluster-a");
    }
}
