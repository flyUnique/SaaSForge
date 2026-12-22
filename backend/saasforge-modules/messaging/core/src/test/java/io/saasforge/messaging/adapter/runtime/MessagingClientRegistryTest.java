package io.saasforge.messaging.adapter.runtime;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessagingTestTargets;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingClientRegistryTest {
    private final MutableClock clock=new MutableClock();
    private final FakeFactory factory=new FakeFactory();
    private final java.util.concurrent.atomic.AtomicBoolean available=new java.util.concurrent.atomic.AtomicBoolean(true);
    private MessagingClientRegistry registry(int capacity) {
        return new MessagingClientRegistry(List.of(factory),(target,envelope) -> new ConnectionAccess(target.reference().connectionId(),
                target.reference().connectionRevisionId(),target.connectionOwner(),target.settings(),() -> {
                    if (!available.get()) throw new IllegalStateException("credential revoked");
                    return io.saasforge.messaging.core.config.BrokerCredentials.none();
                }),
                clock,capacity,Duration.ofSeconds(5));
    }
    @Test void twoKafkaConnectionsAndTheirExactRevisionsUseIndependentClients() {
        try (var registry=registry(4)) {
            var first=target(101L,1001L);var second=target(102L,1002L);var rotated=target(101L,1003L);
            registry.send(first,frame(first));registry.send(second,frame(second));registry.send(first,frame(first));registry.send(rotated,frame(rotated));
            assertThat(factory.opened).hasSize(3);
            assertThat(factory.opened.get("101:1001").sends).hasValue(2);
            assertThat(factory.opened.get("102:1002").sends).hasValue(1);
            assertThat(factory.opened.get("101:1003").sends).hasValue(1);
        }
    }
    @Test void aSecondNodeRejectsRevokedMaterialOnItsCachedProducerWithoutNotification() {
        try (var firstNode=registry(4);var secondNode=registry(4)) {
            var target=target(101L,1001L);
            firstNode.send(target,frame(target));
            secondNode.send(target,frame(target));
            var secondProducer=factory.opened.get("101:1001");
            available.set(false);
            assertThatThrownBy(() -> secondNode.send(target,frame(target))).isInstanceOf(RuntimeException.class);
            assertThat(secondProducer.sends).hasValue(1);
            assertThat(secondProducer.closes).hasValue(1);
        }
    }
    @Test void idleOldRevisionsCloseAndCanBeRebuiltWithoutSelectingANewTarget() {
        try (var registry=registry(1)) {
            var old=target(101L,1001L);registry.send(old,frame(old));
            var first=factory.opened.get("101:1001");clock.advance(Duration.ofSeconds(6));
            registry.evictIdle();assertThat(first.closes).hasValue(1);
            registry.send(old,frame(old));assertThat(factory.creations).hasValue(2);
            assertThat(factory.opened.get("101:1001")).isNotSameAs(first);
        }
    }
    @Test void failedRetiredProducerCloseIsRetriedWithoutClosingItsReplacement() {
        try (var registry=registry(2)) {
            var old=target(101L,1001L);
            registry.send(old,frame(old));
            var first=factory.opened.get("101:1001");
            first.closeFailures.set(1);
            clock.advance(Duration.ofSeconds(6));
            registry.evictIdle();
            registry.send(old,frame(old));
            var replacement=factory.opened.get("101:1001");
            registry.evictIdle();
            assertThat(first.closes).hasValue(2);
            assertThat(replacement.closes).hasValue(0);
        }
    }
    @Test void failedProducerCloseKeepsItsCapacityUntilRetried() {
        try (var registry=registry(1)) {
            var old=target(101L,1001L);var next=target(102L,1002L);
            registry.send(old,frame(old));
            var first=factory.opened.get("101:1001");
            first.closeFailures.set(1);
            assertThatThrownBy(() -> registry.send(next,frame(next))).hasMessageContaining("CAPACITY");
            assertThat(factory.creations).hasValue(1);
            registry.evictIdle();
            registry.send(next,frame(next));
            assertThat(first.closes).hasValue(2);
            assertThat(factory.creations).hasValue(2);
        }
    }
    @Test void closeFailureAfterPartialOpenRetainsTheExactHandleForMaintenance() {
        var key = target(101L,1001L);
        factory.initialCloseFailures=1;
        try (var registry=new MessagingClientRegistry(List.of(factory),(target,envelope) -> {
            var local = new ConnectionAccess(target.reference().connectionId(),target.reference().connectionRevisionId(),
                    target.connectionOwner(),target.settings(),io.saasforge.messaging.core.config.BrokerCredentials::none);
            return new ConnectionAccess(local.key(),local.settings(),local.lease(),() -> {
                throw new IllegalStateException("generation lost during open");
            });
        },clock,1,Duration.ofSeconds(5))) {
            assertThatThrownBy(() -> registry.send(key,frame(key))).hasMessageContaining("OPERATION_FAILED");
            var opened=factory.opened.get("101:1001");
            assertThat(opened.closes).hasValue(1);
            assertThat(opened.sends).hasValue(0);
            registry.evictIdle();
            assertThat(opened.closes).hasValue(2);
        }
    }
    @Test void startupFailureRetainsTheOriginalOwnedHandleWhenItsFirstCloseFails() {
        var first = target(101L, 1001L);
        factory.startFails = true;
        factory.initialCloseFailures = 1;
        try (var registry = registry(1)) {
            assertThatThrownBy(() -> registry.send(first, frame(first))).hasMessageContaining("OPERATION_FAILED");
            var original = factory.opened.get("101:1001");
            assertThat(original.sends).hasValue(0);
            assertThat(original.closes).hasValue(1);
            assertThatThrownBy(() -> registry.send(first, frame(first))).hasMessageContaining("CAPACITY");
            registry.evictIdle();
            assertThat(original.closes).hasValue(2);
            assertThat(factory.creations).hasValue(1);
        }
    }
    @Test void oneFailedConnectionDoesNotPoisonPeersOrExposeSdkCredentialText() {
        factory.badConnection=101L;
        try (var registry=registry(2)) {
            var bad=target(101L,1001L);var good=target(102L,1002L);
            assertThatThrownBy(() -> registry.send(bad,frame(bad))).hasMessageNotContaining("private-sdk-secret").hasNoCause();
            registry.send(good,frame(good));assertThat(factory.opened.get("102:1002").sends).hasValue(1);
        }
    }
    @Test void shutdownDefersClosingAnInFlightClientUntilItsLeaseEnds() throws Exception {
        factory.entered=new CountDownLatch(1);factory.release=new CountDownLatch(1);
        var registry=registry(1);var first=target(101L,1001L);
        try (var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var sending=executor.submit(() -> registry.send(first,frame(first)));
            assertThat(factory.entered.await(5,TimeUnit.SECONDS)).isTrue();
            registry.close();assertThat(factory.opened.get("101:1001").closes).hasValue(0);
            factory.release.countDown();sending.get(5,TimeUnit.SECONDS);
            assertThat(factory.opened.get("101:1001").closes).hasValue(1);
            assertThatThrownBy(() -> registry.send(first,frame(first))).hasMessageContaining("CLOSED");
        } finally { factory.release.countDown();registry.close(); }
    }
    @Test void exactRevocationPreservesTheAdmittedSendAndDoesNotOpenAnotherProducer() throws Exception {
        factory.entered = new CountDownLatch(1);
        factory.release = new CountDownLatch(1);
        var first = target(101L, 1001L);
        var key = new ConnectionAccess.Key(first.connectionOwner(), 101L, 1001L, new ConnectionAccess.Generation(501L, 1, 1, 1));
        var material = new ConnectionAccess(101L, 1001L, first.connectionOwner(), first.settings(), () -> {
            if (!available.get()) throw new IllegalStateException("credential revoked");
            return io.saasforge.messaging.core.config.BrokerCredentials.none();
        });
        try (var registry = new MessagingClientRegistry(List.of(factory), (target, envelope) ->
                new ConnectionAccess(key, target.settings(), material.lease(), material.checkGeneration()), clock, 1, Duration.ofSeconds(5));
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var sending = executor.submit(() -> registry.send(first, frame(first)));
            try {
                assertThat(factory.entered.await(5, TimeUnit.SECONDS)).isTrue();
                var original = factory.opened.get("101:1001");
                available.set(false);
                registry.invalidateBinding(first.connectionOwner(), 501L, 1);
                assertThat(original.closes).hasValue(0);
                assertThatThrownBy(() -> registry.send(first, frame(first))).isInstanceOf(RuntimeException.class);
                factory.release.countDown();
                sending.get(5, TimeUnit.SECONDS);
                assertThat(original.sends).hasValue(1);
                assertThat(original.closes).hasValue(1);
                assertThat(factory.creations).hasValue(1);
            } finally { factory.release.countDown(); }
        }
    }
    private static ResolvedMessageTarget target(Long connection,Long revision) {
        var channel=new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs")));
        return new ResolvedMessageTarget(new MessageTargetReference(MetadataOwner.app(11L),3000L+connection,connection,revision),channel,
                MetadataOwner.app(11L),MessagingTestTargets.settings(MessageBrokerType.KAFKA));
    }
    private static MessageEnvelope frame(ResolvedMessageTarget target) {
        return new MessageEnvelope(ExecutionScope.APP,"message","async-job","key",MessageBrokerType.KAFKA,1L,11L,"trace",Map.of(),"{}",Instant.EPOCH,target.reference());
    }
    private static final class FakeFactory implements BrokerClientFactory {
        final Map<String,FakeProducer> opened=new ConcurrentHashMap<>();
        final AtomicInteger creations=new AtomicInteger();
        Long badConnection;
        int initialCloseFailures;
        boolean startFails;
        CountDownLatch entered;CountDownLatch release;
        @Override public MessageBrokerType brokerType() { return MessageBrokerType.KAFKA; }
        @Override public BrokerProducerHandle openProducer(ConnectionAccess access) {
            if (access.connectionId().equals(badConnection)) throw new IllegalArgumentException("private-sdk-secret");
            access.withMaterial(java.util.function.Function.identity());creations.incrementAndGet();
            var producer=new FakeProducer(entered,release);producer.closeFailures.set(initialCloseFailures);opened.put(access.connectionId()+":"+access.revisionId(),producer);return producer;
        }
        @Override public void openProducer(ConnectionAccess access, Consumer<BrokerProducerHandle> own) {
            own.accept(openProducer(access));
            if (startFails) throw new IllegalStateException("controlled native startup failure");
        }
        @Override public BrokerConsumerHandle openConsumer(ConnectionAccess access,ResolvedSubscription subscription,MessageReceiver receiver) { throw new UnsupportedOperationException("unused unit fixture"); }
    }
    private static final class FakeProducer implements BrokerProducerHandle {
        final AtomicInteger sends=new AtomicInteger();final AtomicInteger closes=new AtomicInteger();final AtomicInteger closeFailures=new AtomicInteger();
        final CountDownLatch entered;final CountDownLatch release;
        FakeProducer(CountDownLatch entered,CountDownLatch release) { this.entered=entered;this.release=release; }
        @Override public void send(MessageEnvelope envelope,MessageChannel channel) {
            if (entered!=null) {
                entered.countDown();
                try { if (!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("unit send timeout"); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException(interrupted); }
            }
            sends.incrementAndGet();
        }
        @Override public void close() {
            closes.incrementAndGet();
            if (closeFailures.getAndUpdate(remaining -> Math.max(0,remaining-1))>0) throw new IllegalStateException("controlled close failure");
        }
    }
    private static final class MutableClock extends Clock {
        private Instant now=Instant.parse("2026-11-06T00:00:00Z");
        void advance(Duration duration) { now=now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
