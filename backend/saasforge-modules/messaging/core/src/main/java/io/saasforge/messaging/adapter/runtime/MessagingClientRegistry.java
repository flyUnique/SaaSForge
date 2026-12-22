package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Producer leases are bounded and exact-revision; SDK creation and shutdown never hold the cache monitor. */
public final class MessagingClientRegistry implements MessageTargetSender,AutoCloseable {
    private final Map<MessageBrokerType,BrokerClientFactory> factories;
    private final MessagingConnectionAccessResolver access;
    private final Clock clock;
    private final int capacity;
    private final Duration idleTimeout;
    private final Map<ConnectionAccess.Key,Entry> entries=new HashMap<>();
    private final Set<Entry> retiring=new HashSet<>();
    private volatile boolean closed;
    public MessagingClientRegistry(List<BrokerClientFactory> factories,MessagingConnectionAccessResolver access,Clock clock,int capacity,Duration idleTimeout) {
        var indexed=new EnumMap<MessageBrokerType,BrokerClientFactory>(MessageBrokerType.class);
        for (var factory:factories) if (indexed.putIfAbsent(factory.brokerType(),factory)!=null) throw new IllegalArgumentException("duplicate Broker client factory");
        this.factories=Map.copyOf(indexed);this.access=Objects.requireNonNull(access);this.clock=Objects.requireNonNull(clock);
        if (capacity<1 || idleTimeout==null || idleTimeout.isNegative() || idleTimeout.isZero()) throw new IllegalArgumentException("invalid client retention budget");
        this.capacity=capacity;this.idleTimeout=idleTimeout;
    }
    @Override public void send(ResolvedMessageTarget target,MessageEnvelope envelope) {
        synchronized(entries) { requireOpen(); }
        var connection=access.resolve(target,envelope);
        if (!target.reference().connectionId().equals(connection.connectionId()) || !target.reference().connectionRevisionId().equals(connection.revisionId())
                || !target.connectionOwner().equals(connection.owner()) || !target.settings().equals(connection.settings()) || !target.reference().equals(envelope.target())) {
            throw new MessageException("MESSAGING_CLIENT_TARGET_MISMATCH");
        }
        var acquired=acquire(connection);
        var entry=acquired.entry();
        try {
            if (acquired.create()) open(entry,connection);
            var producer=entry.ready.join();
            try {
                connection.admit();
                synchronized (entries) {
                    if (entry.retired) throw new MessageException("MESSAGING_CLIENT_GENERATION_RETIRED");
                }
            } catch (RuntimeException failure) {
                retire(entry);
                throw failure;
            }
            producer.send(envelope,target.channel());
        } catch (RuntimeException failure) {
            throw new MessageException("MESSAGING_BROKER_OPERATION_FAILED");
        } finally { release(entry); }
    }
    private Acquisition acquire(ConnectionAccess connection) {
        var key=connection.key();
        boolean evicted=false;
        while (true) {
            Entry victim;
            synchronized (entries) {
                requireOpen();
                var existing=entries.get(key);
                if (existing!=null) {
                    existing.users++;
                    return new Acquisition(existing,false);
                }
                if (entries.size()+retiring.size()<capacity) {
                    var created=new Entry(key,clock.instant(),connection.checkGeneration());
                    created.users=1;entries.put(key,created);
                    return new Acquisition(created,true);
                }
                if (evicted) throw new MessageException("MESSAGING_CLIENT_CAPACITY_EXHAUSTED");
                victim=entries.values().stream().filter(value -> value.users==0 && value.ready.isDone())
                        .min(Comparator.comparing(value -> value.usedAt)).orElse(null);
                if (victim==null) throw new MessageException("MESSAGING_CLIENT_CAPACITY_EXHAUSTED");
                retireLocked(victim);
            }
            if (!closeReady(victim)) throw new MessageException("MESSAGING_CLIENT_CAPACITY_EXHAUSTED");
            evicted=true;
        }
    }
    private void open(Entry entry,ConnectionAccess connection) {
        try {
            var factory=factories.get(connection.settings().brokerType());
            if (factory==null) throw new MessageException("MESSAGING_BROKER_FACTORY_UNAVAILABLE");
            factory.validate(connection.settings());
            factory.openProducer(connection, handle -> {
                synchronized (entries) { entry.handle=Objects.requireNonNull(handle); }
            });
            connection.checkGeneration().run();
            synchronized(entries) {
                if (closed || entry.retired) throw new MessageException("MESSAGING_CLIENT_REGISTRY_CLOSED");
                entry.ready.complete(Objects.requireNonNull(entry.handle));
            }
        } catch (RuntimeException failure) {
            entry.ready.completeExceptionally(new MessageException("MESSAGING_BROKER_CLIENT_OPEN_FAILED"));
            retire(entry);
            throw new MessageException("MESSAGING_BROKER_CLIENT_OPEN_FAILED");
        }
    }
    private void retire(Entry entry) {
        synchronized(entries) { retireLocked(entry); }
        closeReady(entry);
    }
    private void retireLocked(Entry entry) {
        if (entries.remove(entry.key,entry)) {
            entry.retired=true;
            retiring.add(entry);
        }
    }
    private void release(Entry entry) {
        boolean close;
        synchronized(entries) { entry.users--;entry.usedAt=clock.instant();close=entry.retired && entry.users==0; }
        if (close && !closeReady(entry) && closed) closeReady(entry);
    }
    public void invalidateBinding(io.saasforge.metadata.MetadataOwner owner, Long bindingId, long generation) {
        List<Entry> affected;
        synchronized (entries) {
            affected=entries.values().stream().filter(entry -> entry.key.usesBinding(owner,bindingId,generation)).toList();
        }
        affected.forEach(this::retire);
    }
    public void evictIdle() {
        List<Entry> retained;
        List<Entry> closing;
        synchronized(entries) {
            Instant cutoff=clock.instant().minus(idleTimeout);
            var idle=entries.values().stream().filter(entry -> entry.users==0 && !entry.usedAt.isAfter(cutoff)).toList();
            idle.forEach(this::retireLocked);
            retained=List.copyOf(entries.values());
            closing=List.copyOf(retiring);
        }
        closing.forEach(this::closeReady);
        for (var entry : retained) {
            try {
                entry.checkGeneration.run();
            } catch (RuntimeException unavailable) {
                retire(entry);
            }
        }
    }
    @Override public void close() {
        List<Entry> closing;
        synchronized(entries) {
            closed=true;
            List.copyOf(entries.values()).forEach(this::retireLocked);
            closing=List.copyOf(retiring);
        }
        for (var entry : closing) {
            if (!closeReady(entry)) closeReady(entry);
        }
    }
    private boolean closeReady(Entry entry) {
        BrokerProducerHandle handle;
        synchronized(entries) {
            if (!retiring.contains(entry)) return true;
            if (entry.users!=0 || entry.closing) return false;
            entry.closing=true;handle=entry.handle;
        }
        boolean succeeded=false;
        try {
            if (handle!=null) handle.close();
            succeeded=true;
            return true;
        } catch (RuntimeException failure) {
            // Keep the original SDK instance and its capacity until the maintenance pass retries it.
            return false;
        } finally {
            synchronized (entries) {
                entry.closing=false;
                if (succeeded) retiring.remove(entry);
            }
        }
    }
    private record Acquisition(Entry entry,boolean create) { }
    private void requireOpen() { if (closed) throw new MessageException("MESSAGING_CLIENT_REGISTRY_CLOSED"); }
    private static final class Entry {
        final ConnectionAccess.Key key;final Runnable checkGeneration;final CompletableFuture<BrokerProducerHandle> ready=new CompletableFuture<>();
        Instant usedAt;int users;boolean retired;boolean closing;BrokerProducerHandle handle;
        Entry(ConnectionAccess.Key key,Instant now,Runnable checkGeneration) { this.key=key;usedAt=now;this.checkGeneration=checkGeneration; }
    }
}
