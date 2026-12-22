package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.SubscriptionNodeState;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerConsumerHandle;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/** Shared control scan never performs Broker initialization or shutdown under its reconciliation lock. */
public final class MessagingSubscriptionCoordinator implements AutoCloseable {
    private final MessagingSubscriptionCatalog catalog;
    private final MessagingConnectionAccessResolver access;
    private final Map<MessageBrokerType,BrokerClientFactory> factories;
    private final MessageReceiver receiver;
    private final MessagingSubscriptionObservationRepository observations;
    private final MessagingNodeIdentity node;
    private final Clock clock;
    private final int batchSize;
    private final int maxConsumers;
    private final Duration stopTimeout;
    private final LongSupplier ids;
    private final Executor lifecycle;
    private final Map<Long,Slot> applied=new ConcurrentHashMap<>();
    private final Set<Long> openingConnections=ConcurrentHashMap.newKeySet();
    private final ReentrantLock reconciliation=new ReentrantLock();
    private final AtomicBoolean closed=new AtomicBoolean();
    private Long desiredCursor;
    private long appliedCursor;

    public MessagingSubscriptionCoordinator(MessagingSubscriptionCatalog catalog,MessagingConnectionAccessResolver access,
            List<BrokerClientFactory> factories,MessageReceiver receiver,MessagingSubscriptionObservationRepository observations,
            MessagingNodeIdentity node,Clock clock,int batchSize,int maxConsumers,Duration stopTimeout,LongSupplier ids,Executor lifecycle) {
        this.catalog=Objects.requireNonNull(catalog);this.access=Objects.requireNonNull(access);this.receiver=Objects.requireNonNull(receiver);
        this.observations=Objects.requireNonNull(observations);this.node=Objects.requireNonNull(node);this.clock=Objects.requireNonNull(clock);
        this.ids=Objects.requireNonNull(ids);this.lifecycle=Objects.requireNonNull(lifecycle);
        if (batchSize<1 || maxConsumers<1 || stopTimeout==null || stopTimeout.isNegative() || stopTimeout.isZero()) throw new IllegalArgumentException("invalid reconciliation budget");
        this.batchSize=batchSize;this.maxConsumers=maxConsumers;this.stopTimeout=stopTimeout;
        var indexed=new EnumMap<MessageBrokerType,BrokerClientFactory>(MessageBrokerType.class);
        for (var factory:factories) if (indexed.putIfAbsent(factory.brokerType(),factory)!=null) throw new IllegalArgumentException("duplicate Broker client factory");
        this.factories=Map.copyOf(indexed);
    }
    public void reconcile() {
        if (closed.get() || !reconciliation.tryLock()) return;
        try {
            var maintenanceDeadline=clock.instant().plusSeconds(2);
            var existing=applied.values().stream().sorted(Comparator.comparing(slot -> slot.source.root().id())).toList();
            int checked=0;
            for (var slot:existing) {
                if (slot.source.root().id()<=appliedCursor) continue;
                appliedCursor=slot.source.root().id();
                var current=catalog.current(node,slot.source.root().owner(),slot.source.root().id());
                if (current.isEmpty() || !current.get().activeRevisionId().equals(slot.source.revision().id())) requestStop(slot,"DESIRED_CHANGED",SubscriptionNodeState.STOPPED);
                else reconcileRoot(current.get());
                if (++checked>=batchSize || clock.instant().isAfter(maintenanceDeadline)) break;
            }
            if (existing.isEmpty() || appliedCursor>=existing.getLast().source.root().id()) appliedCursor=0;
            var desired=catalog.assigned(node,desiredCursor,batchSize);
            if (desired.isEmpty() && desiredCursor!=null) { desiredCursor=null;desired=catalog.assigned(node,null,batchSize); }
            var deadline=clock.instant().plusSeconds(3);
            for (var root:desired) {
                if (closed.get()) break;
                desiredCursor=root.id();reconcileRoot(root);
                if (clock.instant().isAfter(deadline)) break;
            }
        } finally { reconciliation.unlock(); }
    }
    private void reconcileRoot(MessagingSubscription root) {
        try {
            var source=catalog.resolve(node,root);
            var existing=applied.get(root.id());
            if (existing!=null) {
                if (!existing.source.revision().id().equals(source.revision().id())) requestStop(existing,"REVISION_CHANGED",SubscriptionNodeState.STOPPED);
                else if (existing.stopping()) {
                    requestStop(existing,"CONFIGURATION_UNAVAILABLE",SubscriptionNodeState.FAILED);
                } else {
                    existing.connection.checkGeneration().run();
                    existing.draining=source.draining();
                    if (!existing.opening.get()) heartbeat(existing);
                }
                return;
            }
            if (applied.size()>=maxConsumers) { observe(root,SubscriptionNodeState.FAILED,"CONSUMER_CAPACITY_EXHAUSTED");return; }
            var factory=factories.get(source.target().channel().brokerType());
            if (factory==null) throw new MessageException("MESSAGING_BROKER_FACTORY_UNAVAILABLE");
            var connection=access.resolveSubscription(node,source);
            if (!connection.connectionId().equals(source.target().reference().connectionId()) || !connection.revisionId().equals(source.target().reference().connectionRevisionId())
                    || !connection.owner().equals(source.target().connectionOwner()) || !connection.settings().equals(source.target().settings())) {
                throw new MessageException("MESSAGING_SUBSCRIPTION_CONNECTION_MISMATCH");
            }
            factory.validate(connection.settings());
            if (!openingConnections.add(connection.connectionId())) { observe(root,SubscriptionNodeState.STARTING,"CONNECTION_INITIALIZATION_PENDING");return; }
            var slot=new Slot(source,connection);applied.put(root.id(),slot);observe(source,SubscriptionNodeState.STARTING,null);
            try {
                lifecycle.execute(() -> start(slot,factory));
            } catch (RuntimeException rejected) {
                openingConnections.remove(connection.connectionId());applied.remove(root.id(),slot);slot.finished.countDown();
                observe(root,SubscriptionNodeState.FAILED,"LIFECYCLE_EXECUTION_UNAVAILABLE");
            }
        } catch (RuntimeException failure) {
            var old=applied.get(root.id());
            if (noLongerDesired(root)) {
                if (old!=null) requestStop(old,"DESIRED_CHANGED",SubscriptionNodeState.STOPPED);
                else observe(root,SubscriptionNodeState.STOPPED,"DESIRED_CHANGED");
                return;
            }
            if (old!=null) requestStop(old,"CONFIGURATION_UNAVAILABLE",SubscriptionNodeState.FAILED);
            observe(root,SubscriptionNodeState.FAILED,"BROKER_CLIENT_FAILED");
        }
    }
    private boolean noLongerDesired(MessagingSubscription observed) {
        try {
            var current=catalog.current(node,observed.owner(),observed.id());
            return current.isEmpty() || !Objects.equals(current.get().activeRevisionId(),observed.activeRevisionId());
        } catch (RuntimeException unavailable) {
            // Only a confirmed desired-state change permits a normal stop; read failures remain failures.
            return false;
        }
    }
    private void start(Slot slot,BrokerClientFactory factory) {
        var connection=slot.connection;
        try {
            if (closed.get() || slot.stopping() || !current(slot.source)) { requestStop(slot,"STALE_DESIRED",SubscriptionNodeState.STOPPED);return; }
            connection.admit();
            slot.handle=factory.openConsumer(connection,slot.source,(frame,actual) -> {
                if (!slot.active.get() || closed.get() || !actual.equals(slot.source.receiveContext()) || !current(slot.source)) {
                    throw new MessageException("MESSAGING_SUBSCRIPTION_NO_LONGER_CURRENT");
                }
                receiver.receive(frame,actual,() -> {
                    try {
                        access.admitFrame(node,slot.source,connection,frame);
                    } catch (RuntimeException denied) {
                        // Do not acknowledge the frame. Reconciliation retires an unavailable local generation.
                        throw new MessageException("MESSAGING_SUBSCRIPTION_FRAME_UNAVAILABLE");
                    }
                },connection.checkGeneration());
            });
            if (closed.get() || slot.stopping() || !current(slot.source)) { requestStop(slot,"STALE_DESIRED",SubscriptionNodeState.STOPPED);return; }
            connection.admit();
            slot.active.set(true);slot.handle.startPolling();
            if (closed.get() || slot.stopping() || !current(slot.source)) { requestStop(slot,"STALE_DESIRED",SubscriptionNodeState.STOPPED);return; }
            heartbeat(slot);
        } catch (RuntimeException failure) {
            requestStop(slot,"CLIENT_START_FAILED",SubscriptionNodeState.FAILED);
        } finally {
            openingConnections.remove(connection.connectionId());slot.opening.set(false);
            // This worker owns unfinished initialization, including cleanup after executor shutdown.
            if (slot.stopping() && slot.stopQueued.compareAndSet(false,true)) stop(slot);
        }
    }
    private void heartbeat(Slot slot) {
        synchronized (slot) {
            if (closed.get() || slot.stopping() || !current(slot.source)) return;
            observe(slot.source,slot.handle.isReady()?(slot.draining?SubscriptionNodeState.DRAINING:SubscriptionNodeState.RUNNING):SubscriptionNodeState.STARTING,null);
        }
    }
    private boolean current(ResolvedSubscription source) {
        return catalog.current(node,source.root().owner(),source.root().id())
                .filter(root -> source.revision().id().equals(root.activeRevisionId()) && node.workerGroup().equals(root.workerGroup())).isPresent();
    }
    private void requestStop(Slot slot,String reason,SubscriptionNodeState terminal) {
        synchronized (slot) {
            if (slot.termination.compareAndSet(null,new Termination(reason,terminal))) {
                slot.active.set(false);observe(slot.source,SubscriptionNodeState.STOPPING,reason);
            }
        }
        if (slot.opening.get() || slot.finished.getCount()==0 || !slot.stopQueued.compareAndSet(false,true)) return;
        try { lifecycle.execute(() -> stop(slot)); }
        catch (RuntimeException rejected) { slot.stopQueued.set(false);observe(slot.source,SubscriptionNodeState.STOPPING,"LIFECYCLE_EXECUTION_UNAVAILABLE"); }
    }
    private void stop(Slot slot) {
        slot.active.set(false);
        var termination=Objects.requireNonNull(slot.termination.get());
        try {
            if (slot.handle!=null) {
                if (!slot.drainAttempted) {
                    try {
                        slot.handle.stopPolling();
                        if (!slot.handle.awaitQuiescence(stopTimeout)) slot.drainWarning="DRAIN_TIMEOUT";
                    } catch (RuntimeException failure) {
                        slot.drainWarning="CLIENT_STOP_FAILED";
                    }
                    slot.drainAttempted=true;
                }
                slot.handle.close();
            }
        } catch (RuntimeException failure) {
            observe(slot.source,SubscriptionNodeState.FAILED,"CLIENT_CLOSE_FAILED");
            slot.stopQueued.set(false);
            if (closed.get() && slot.shutdownRetry.compareAndSet(false,true) && slot.stopQueued.compareAndSet(false,true)) {
                stop(slot);
            }
            return;
        }
        String result=slot.drainWarning==null ? termination.reason() : slot.drainWarning;
        var terminal="CLIENT_STOP_FAILED".equals(result) ? SubscriptionNodeState.FAILED : termination.state();
        observe(slot.source,terminal,result);
        applied.remove(slot.source.root().id(),slot);
        slot.finished.countDown();
    }
    public void invalidateBinding(io.saasforge.metadata.MetadataOwner owner, Long bindingId, long generation) {
        applied.values().stream().filter(slot -> slot.connection.key().usesBinding(owner,bindingId,generation))
                .forEach(slot -> requestStop(slot,"CREDENTIAL_UNAVAILABLE",SubscriptionNodeState.FAILED));
    }
    private void observe(ResolvedSubscription source,SubscriptionNodeState state,String error) { observe(source.root(),state,error); }
    private void observe(MessagingSubscription root,SubscriptionNodeState state,String error) {
        try { observations.upsert(new MessagingSubscriptionObservation(ids.getAsLong(),root.owner(),root.id(),root.activeRevisionId(),node,state,error,clock.instant(),clock.instant())); }
        catch (RuntimeException unavailable) { /* A missing persisted heartbeat is observed as stale, never fabricated. */ }
    }
    @Override public void close() {
        if (!closed.compareAndSet(false,true)) return;
        List<Slot> slots;
        reconciliation.lock();
        try { slots=new ArrayList<>(applied.values());for (var slot:slots) requestStop(slot,"NODE_STOPPED",SubscriptionNodeState.STOPPED); }
        finally { reconciliation.unlock(); }
        long deadline=System.nanoTime()+stopTimeout.toNanos();
        for (var slot:slots) {
            long remaining=deadline-System.nanoTime();if (remaining<=0) break;
            try { slot.finished.await(remaining,TimeUnit.NANOSECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt();break; }
        }
    }
    private record Termination(String reason,SubscriptionNodeState state) { }
    private static final class Slot {
        final ResolvedSubscription source;
        final ConnectionAccess connection;
        final AtomicBoolean active=new AtomicBoolean();
        final AtomicBoolean opening=new AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicReference<Termination> termination=new java.util.concurrent.atomic.AtomicReference<>();
        final AtomicBoolean stopQueued=new AtomicBoolean();
        final AtomicBoolean shutdownRetry=new AtomicBoolean();
        final CountDownLatch finished=new CountDownLatch(1);
        volatile BrokerConsumerHandle handle;
        boolean drainAttempted;
        String drainWarning;
        volatile boolean draining;
        boolean stopping() { return termination.get()!=null; }
        Slot(ResolvedSubscription source, ConnectionAccess connection) { this.source=source;this.connection=connection;this.draining=source.draining(); }
    }
}
