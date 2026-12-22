package io.saasforge.messaging.adapter.runtime;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.MessagingTestTargets;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.SubscriptionNodeState;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingGroupNames;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;

class MessagingSubscriptionCoordinatorTest {
    private final Instant now=Instant.parse("2026-11-06T00:00:00Z");
    private final MessagingNodeIdentity node=new MessagingNodeIdentity(1L,"node-a","boot-a","workers");
    private final Catalog catalog=new Catalog();
    private final Factory factory=new Factory();
    private boolean materialAvailable=true;
    private final List<MessagingSubscriptionObservation> observations=new java.util.concurrent.CopyOnWriteArrayList<>();
    private int capacity=64;
    private java.util.concurrent.Executor lifecycle=Runnable::run;
    private final AtomicLong ids=new AtomicLong(10000);
    private MessagingSubscriptionCoordinator coordinator() {
        MessagingConnectionAccessResolver access=new MessagingConnectionAccessResolver() {
            @Override public ConnectionAccess resolve(ResolvedMessageTarget target,MessageEnvelope envelope) { throw new AssertionError("consumer startup must not invent a message tenant"); }
            @Override public ConnectionAccess resolveSubscription(MessagingNodeIdentity node,ResolvedSubscription subscription) {
                var t=subscription.target();
                var local=new ConnectionAccess(t.reference().connectionId(),t.reference().connectionRevisionId(),t.connectionOwner(),t.settings(),() -> {
                    if (!materialAvailable) throw new IllegalStateException("credential revoked");
                    return io.saasforge.messaging.core.config.BrokerCredentials.none();
                });
                return new ConnectionAccess(local.key(),local.settings(),local.lease(),local::admit);
            }
        };
        return new MessagingSubscriptionCoordinator(catalog,access,List.of(factory),(frame,source) -> { },observations::add,node,
                Clock.fixed(now,ZoneOffset.UTC),32,capacity,Duration.ofMillis(50),ids::incrementAndGet,lifecycle);
    }
    @Test void desiredConfigurationIsSeparateFromObservedRuntimeAndOneFailureDoesNotStopPeers() {
        catalog.values.put(1L,subscription(1L,1L));catalog.values.put(2L,subscription(2L,1L));factory.bad=2L;
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            assertThat(observations).anySatisfy(o -> { assertThat(o.subscriptionId()).isEqualTo(1L);assertThat(o.state()).isEqualTo(SubscriptionNodeState.RUNNING); });
            assertThat(observations).anySatisfy(o -> { assertThat(o.subscriptionId()).isEqualTo(2L);assertThat(o.state()).isEqualTo(SubscriptionNodeState.FAILED);assertThat(o.errorCode()).doesNotContain("private-secret"); });
        }
    }
    @Test void explicitDrainingKeepsTheSameHandlePollingUntilAnExplicitStop() {
        var source=subscription(1L,1L);catalog.values.put(1L,source);
        try (var coordinator=coordinator()) {
            coordinator.reconcile();var handle=factory.handles.get(11L);
            catalog.values.put(1L,new ResolvedSubscription(source.root(),source.revision(),source.target(),true));
            coordinator.reconcile();
            assertThat(observations.getLast().state()).isEqualTo(SubscriptionNodeState.DRAINING);
            assertThat(handle.actions).containsExactly("start");
            catalog.values.clear();coordinator.reconcile();
            assertThat(handle.actions).containsExactly("start","stop","drain","close");
        }
    }
    @Test void retainedSubscriptionStopsPollingWhenMaterialIsRevokedWithoutNotification() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            var handle=factory.handles.get(11L);
            materialAvailable=false;
            coordinator.reconcile();
            assertThat(handle.actions).containsExactly("start","stop","drain","close");
        }
    }
    @Test void failedCloseRetriesTheExactSlotBeforeStartingItsReplacement() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            var old=factory.handles.get(11L);
            old.closeFailures.set(2);
            catalog.values.put(1L,subscription(1L,2L));
            coordinator.reconcile();
            assertThat(factory.handles).doesNotContainKey(12L);
            coordinator.reconcile();
            assertThat(old.actions).containsExactly("start","stop","drain","close","close","close");
            assertThat(factory.handles.get(12L).actions).containsExactly("start");
        }
    }
    @Test void disableStopsNewPollBeforeDrainAndClose() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();var handle=factory.handles.get(11L);catalog.values.clear();coordinator.reconcile();
            assertThat(handle.actions).containsExactly("start","stop","drain","close");
            assertThat(observations.getLast().state()).isEqualTo(SubscriptionNodeState.STOPPED);
        }
    }
    @Test void disableBetweenCandidateReadAndResolutionStillStopsNormally() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();var handle=factory.handles.get(11L);
            catalog.beforeResolve=() -> {
                catalog.values.remove(1L);
                throw new io.saasforge.messaging.core.MessageException("CONFIGURATION_UNAVAILABLE");
            };
            coordinator.reconcile();
            assertThat(handle.actions).containsExactly("start","stop","drain","close");
            assertThat(observations.getLast().state()).isEqualTo(SubscriptionNodeState.STOPPED);
        }
    }
    @Test void resolutionFailureWhileStillDesiredRemainsAFailure() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            catalog.beforeResolve=() -> { throw new io.saasforge.messaging.core.MessageException("CONFIGURATION_UNAVAILABLE"); };
            coordinator.reconcile();
            assertThat(observations.getLast().state()).isEqualTo(SubscriptionNodeState.FAILED);
        }
    }
    @Test void aRevisionThatBecameObsoleteDuringCreationCannotStartPollingOrBePublishedAsRunning() {
        catalog.values.put(1L,subscription(1L,1L));factory.duringOpen=() -> { catalog.values.put(1L,subscription(1L,2L));factory.duringOpen=() -> { }; };
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            assertThat(factory.handles.get(11L).actions).doesNotContain("start").contains("close");
            assertThat(observations).noneSatisfy(o -> assertThat(o.state()).isEqualTo(SubscriptionNodeState.RUNNING));
            coordinator.reconcile();coordinator.reconcile();
            assertThat(factory.handles.get(12L).actions).contains("start");
        }
    }
    @Test void anOldHeartbeatIsDisplayedAsStaleWithoutRewritingTheRecordedState() {
        catalog.values.put(1L,subscription(1L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();var observed=observations.getLast();
            assertThat(observed.effectiveStatus(now.plusSeconds(20),Duration.ofSeconds(10))).isEqualTo("STALE");
            assertThat(observed.state()).isEqualTo(SubscriptionNodeState.RUNNING);
        }
    }
    @Test void boundsLiveConsumerHandlesAndReleasesCapacityWhenDisabled() {
        capacity=1;catalog.values.put(1L,subscription(1L,1L));catalog.values.put(2L,subscription(2L,1L));
        try (var coordinator=coordinator()) {
            coordinator.reconcile();
            assertThat(factory.handles).hasSize(1);
            assertThat(observations).anySatisfy(o -> assertThat(o.errorCode()).isEqualTo("CONSUMER_CAPACITY_EXHAUSTED"));
            catalog.values.remove(1L);coordinator.reconcile();
            assertThat(factory.handles.get(11L).actions).contains("close");
            assertThat(factory.handles.get(21L).actions).contains("start");
        }
    }
    @Test void slowStartupDoesNotBlockAnotherConnectionsActivationStopOrHeartbeat() throws Exception {
        catalog.values.put(1L,subscription(1L,1L));catalog.values.put(2L,subscription(2L,1L,201L));factory.blocked=1L;
        var workers=java.util.concurrent.Executors.newFixedThreadPool(3);lifecycle=workers;var coordinator=coordinator();
        try {
            var scan=workers.submit(coordinator::reconcile);
            assertThat(factory.entered.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            scan.get(400,java.util.concurrent.TimeUnit.MILLISECONDS);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(() ->
                    assertThat(observations).anySatisfy(o -> { assertThat(o.subscriptionId()).isEqualTo(2L);assertThat(o.state()).isEqualTo(SubscriptionNodeState.RUNNING); }));
            catalog.values.remove(2L);coordinator.reconcile();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(factory.handles.get(21L).actions).contains("close"));
            assertThat(factory.handles.get(11L).actions).doesNotContain("start");
        } finally { factory.release.countDown();coordinator.close();workers.shutdownNow();workers.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS); }
    }
    @Test void slowStopDoesNotBlockOtherConnectionsOrTheirHeartbeats() throws Exception {
        catalog.values.put(1L,subscription(1L,1L));catalog.values.put(2L,subscription(2L,1L,201L));
        var workers=java.util.concurrent.Executors.newFixedThreadPool(4);lifecycle=workers;var coordinator=coordinator();
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        try {
            coordinator.reconcile();org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(factory.handles.get(21L).actions).contains("start"));
            factory.handles.get(11L).onStop=() -> { entered.countDown();try { release.await(10,java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); } };
            catalog.values.remove(1L);workers.submit(coordinator::reconcile).get(400,java.util.concurrent.TimeUnit.MILLISECONDS);
            assertThat(entered.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            long previous=observations.stream().filter(o -> o.subscriptionId().equals(2L)).count();
            catalog.values.put(3L,subscription(3L,1L,301L));coordinator.reconcile();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(factory.handles.get(31L).actions).contains("start"));
            assertThat(observations.stream().filter(o -> o.subscriptionId().equals(2L)).count()).isGreaterThan(previous);
        } finally { release.countDown();coordinator.close();workers.shutdownNow();workers.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS); }
    }
    @Test void nodeCloseIsBoundedAndLateStartupCannotBecomeCurrent() throws Exception {
        catalog.values.put(1L,subscription(1L,1L));factory.blocked=1L;
        var workers=java.util.concurrent.Executors.newFixedThreadPool(3);lifecycle=workers;var coordinator=coordinator();
        try {
            coordinator.reconcile();assertThat(factory.entered.await(2,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            workers.submit(coordinator::close).get(400,java.util.concurrent.TimeUnit.MILLISECONDS);
            factory.release.countDown();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> assertThat(factory.handles.get(11L).actions).contains("close").doesNotContain("start"));
            assertThat(observations).noneSatisfy(o -> assertThat(o.state()).isEqualTo(SubscriptionNodeState.RUNNING));
        } finally { factory.release.countDown();coordinator.close();workers.shutdownNow();workers.awaitTermination(3,java.util.concurrent.TimeUnit.SECONDS); }
    }
    private ResolvedSubscription subscription(Long id,Long version) { return subscription(id,version,101L); }
    private ResolvedSubscription subscription(Long id,Long version,Long connectionId) {
        var owner=MetadataOwner.app(11L);Long revision=id*10+version;
        var root=new MessagingSubscription(id,owner,"sub-"+id,"Subscription","workers",MessagingConfigurationStatus.ACTIVE,revision,version,version,9001L,now,9001L,now);
        var settings=new SubscriptionSettings("worker","workers",null,null,MessagingInitialPosition.EARLIEST,1);
        var body=new MessagingSubscriptionRevision(revision,owner,id,version,new BindingRevisionReference(owner,301L),connectionId,"workers",settings,MessagingGroupNames.qualify(owner,id,"workers"),null,9001L,now);
        var target=new ResolvedMessageTarget(new MessageTargetReference(owner,301L,connectionId,102L),new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs"))),owner,MessagingTestTargets.settings(MessageBrokerType.KAFKA));
        return new ResolvedSubscription(root,body,target);
    }
    private static final class Catalog implements MessagingSubscriptionCatalog {
        final Map<Long,ResolvedSubscription> values=new java.util.concurrent.ConcurrentSkipListMap<>();
        Runnable beforeResolve=() -> { };
        @Override public List<MessagingSubscription> assigned(MessagingNodeIdentity node,Long after,int limit) { return values.values().stream().map(ResolvedSubscription::root).filter(r -> after==null || r.id()>after).limit(limit).toList(); }
        @Override public Optional<MessagingSubscription> current(MessagingNodeIdentity node,MetadataOwner owner,Long id) { return Optional.ofNullable(values.get(id)).map(ResolvedSubscription::root); }
        @Override public ResolvedSubscription resolve(MessagingNodeIdentity node,MessagingSubscription root) { beforeResolve.run();return values.get(root.id()); }
    }
    private static final class Factory implements BrokerClientFactory {
        final Map<Long,Handle> handles=new java.util.concurrent.ConcurrentHashMap<>();Long bad;
        volatile Long blocked;final java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1);final java.util.concurrent.CountDownLatch release=new java.util.concurrent.CountDownLatch(1);Runnable duringOpen=() -> { };
        @Override public MessageBrokerType brokerType() { return MessageBrokerType.KAFKA; }
        @Override public BrokerProducerHandle openProducer(ConnectionAccess access) { throw new AssertionError("unused producer"); }
        @Override public BrokerConsumerHandle openConsumer(ConnectionAccess access,ResolvedSubscription subscription,MessageReceiver receiver) {
            if (subscription.root().id().equals(bad)) throw new IllegalArgumentException("private-secret");
            var handle=new Handle();handles.put(subscription.revision().id(),handle);
            if (subscription.root().id().equals(blocked)) {
                entered.countDown();
                try { if (!release.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("blocked startup timed out"); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException(interrupted); }
            }
            duringOpen.run();return handle;
        }
    }
    private static final class Handle implements BrokerConsumerHandle {
        final List<String> actions=new java.util.concurrent.CopyOnWriteArrayList<>();
        @Override public void startPolling() { actions.add("start"); }
        @Override public boolean isReady() { return actions.contains("start"); }
        volatile Runnable onStop=() -> { };
        final java.util.concurrent.atomic.AtomicInteger closeFailures=new java.util.concurrent.atomic.AtomicInteger();
        @Override public void stopPolling() { actions.add("stop");onStop.run(); }
        @Override public boolean awaitQuiescence(Duration timeout) { actions.add("drain");return true; }
        @Override public void close() {
            actions.add("close");
            if (closeFailures.getAndUpdate(remaining -> Math.max(0,remaining-1))>0) throw new IllegalStateException("controlled close failure");
        }
    }
}
