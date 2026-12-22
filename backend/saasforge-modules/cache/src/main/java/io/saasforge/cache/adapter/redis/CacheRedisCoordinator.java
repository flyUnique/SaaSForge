package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheNodeStatus;
import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.port.CacheLayer;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Optional Redis observations never prevent process startup; poll-based policy convergence remains independent. */
public final class CacheRedisCoordinator implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CacheRedisCoordinator.class);
    private final RedissonClient redis;
    private final String environment;
    private final CacheLayer local;
    private final AtomicCachePolicySnapshotStore snapshots;
    private final Clock clock;
    private final String nodeId = UUID.randomUUID().toString();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("cache-redis-hints").factory());
    private volatile Runnable refresh = () -> { };
    private RedisInvalidationBus invalidations;
    private RedisCachePolicyChangeSubscriber policies;
    private final RedisCacheNodeStatusStore nodes;
    public CacheRedisCoordinator(RedissonClient redis, String environment, CacheLayer local, AtomicCachePolicySnapshotStore snapshots, Clock clock) {
        this.redis = redis; this.environment = environment; this.local = local; this.snapshots = snapshots; this.clock = clock;
        this.nodes = redis == null ? null : new RedisCacheNodeStatusStore(redis, environment, clock, Duration.ofSeconds(15));
    }
    public void start() { if (redis != null) executor.scheduleWithFixedDelay(this::maintain, 0, 5, TimeUnit.SECONDS); }
    public void onPolicyHint(Runnable refresh) { this.refresh = refresh; }
    private synchronized void maintain() {
        try {
            if (invalidations == null) invalidations = new RedisInvalidationBus(redis, environment, local::clear);
            if (policies == null) policies = new RedisCachePolicyChangeSubscriber(redis, environment, () -> refresh.run());
            nodes.write(current());
        } catch (RuntimeException failure) { local.clear(); LOG.debug("Redis cache coordination unavailable ({})", failure.getClass().getSimpleName()); }
    }
    public void publishPolicy() { if (redis != null) redis.getTopic("saasforge:cache:policy:" + CacheAddress.hash(environment), StringCodec.INSTANCE).publish("refresh"); }
    public void publishInvalidation(String digest) { if (redis != null) redis.getTopic("saasforge:cache:invalidate:" + CacheAddress.hash(environment), StringCodec.INSTANCE).publish(digest); }
    public CacheNodeStatus current() {
        var state = snapshots.state(); Map<String, Long> revisions = new HashMap<>();
        state.snapshot().revisions().forEach((scope, version) -> revisions.put(CacheNodeStatus.scopeKey(scope), version));
        return new CacheNodeStatus(nodeId, clock.instant(), state.snapshot().verifiedAt(), state.snapshot().initialized(), state.unsafe(), state.failureCode(), revisions);
    }
    public List<CacheNodeStatus> observations() {
        Map<String, CacheNodeStatus> all = new HashMap<>();
        if (nodes != null) try { nodes.readFresh().forEach(status -> all.put(status.nodeId(), status)); } catch (RuntimeException ignored) { /* No peer evidence. */ }
        var current = current(); all.put(current.nodeId(), current); return List.copyOf(all.values());
    }
    @Override public synchronized void close() { executor.shutdownNow(); if (invalidations != null) invalidations.close(); if (policies != null) policies.close(); }
}
