package io.saasforge.cache.core;

import io.saasforge.cache.port.CacheLayer;
import io.saasforge.cache.port.CacheReadGuard;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

public final class DefaultCacheGateway implements CacheGateway {
    private final io.saasforge.cache.port.CacheMetrics metrics;
    private final CacheInvalidationRetry invalidationRetry;
    private final String environment;
    private final CachePolicyResolver policies;
    private final CacheLayer local;
    private final CacheLayer redis;
    private final CacheLoadCoordinator loads;
    private final CacheReadGuard guard;
    private final Clock clock;
    private final java.util.function.Consumer<String> invalidationPublisher;
    public DefaultCacheGateway(String environment, CachePolicyResolver policies, CacheLayer local, CacheLayer redis,
                               CacheLoadCoordinator loads, CacheReadGuard guard, Clock clock) {
        this(environment, policies, local, redis, loads, guard, clock, digest -> { });
    }
    public DefaultCacheGateway(String environment, CachePolicyResolver policies, CacheLayer local, CacheLayer redis,
                               CacheLoadCoordinator loads, CacheReadGuard guard, Clock clock, java.util.function.Consumer<String> invalidationPublisher) {
        this(environment, policies, local, redis, loads, guard, clock, invalidationPublisher, null);
    }
    public DefaultCacheGateway(String environment, CachePolicyResolver policies, CacheLayer local, CacheLayer redis,
            CacheLoadCoordinator loads, CacheReadGuard guard, Clock clock, java.util.function.Consumer<String> invalidationPublisher, CacheInvalidationRetry invalidationRetry) {
        this(environment, policies, local, redis, loads, guard, clock, invalidationPublisher, invalidationRetry, io.saasforge.cache.port.CacheMetrics.noop());
    }
    public DefaultCacheGateway(String environment, CachePolicyResolver policies, CacheLayer local, CacheLayer redis,
            CacheLoadCoordinator loads, CacheReadGuard guard, Clock clock, java.util.function.Consumer<String> invalidationPublisher,
            CacheInvalidationRetry invalidationRetry, io.saasforge.cache.port.CacheMetrics metrics) {
        this.metrics = metrics;
        this.invalidationRetry = invalidationRetry;
        if (environment == null || environment.isBlank()) throw new IllegalArgumentException("Cache environment required");
        this.environment = environment; this.policies = policies; this.local = local; this.redis = redis;
        this.loads = loads; this.guard = guard; this.clock = clock; this.invalidationPublisher = invalidationPublisher;
    }
    @Override public boolean enabled(CacheSceneDefinition<?, ?> scene, CacheDataScope scope) {
        Objects.requireNonNull(scene); Objects.requireNonNull(scope);
        return allowsSharedRead(scene) && policies.resolve(scene.code(), scope).policy().mode() != CacheMode.OFF;
    }
    private boolean allowsSharedRead(CacheSceneDefinition<?, ?> scene) {
        return guard.allowSharedCache() || scene.exactReadOnlyContent() && guard.isReadOnlyTransaction();
    }
    @Override public <K, V> CacheRead<V> getOrLoad(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key, Supplier<CacheLoadResult<V>> loader) {
        Objects.requireNonNull(scope); Objects.requireNonNull(loader);
        var resolved = policies.resolve(scene.code(), scope);
        var policy = resolved.policy();
        boolean callerThread = scene.exactReadOnlyContent() && guard.isReadOnlyTransaction();
        if (policy.mode() == CacheMode.OFF || !allowsSharedRead(scene)) return direct(loader);
        policy.validate(scene, redis != null);
        var address = CacheAddress.of(environment, scene, scope, key, resolved.generation());
        boolean useLocal = policy.mode() == CacheMode.LOCAL || policy.mode() == CacheMode.TIERED;
        boolean useRedis = policy.mode() == CacheMode.REDIS || policy.mode() == CacheMode.TIERED;
        Duration markerTtl = scene.maximumTtl().plus(loads.timeout()).plusSeconds(1);
        CacheLayer.Lookup localRead = useLocal ? local.read(address, policy, markerTtl) : null;
        if (localRead != null && valid(localRead.entry(), scene, policy)) {
            var decoded = tryDecode(localRead.entry(), scene, CacheRead.Origin.L1, policy);
            if (decoded != null) return decoded;
        }
        CacheLayer.Lookup remote = null;
        if (useRedis) {
            try {
                remote = redis.read(address, policy, markerTtl);
                if (valid(remote.entry(), scene, policy)) {
                    var result = tryDecode(remote.entry(), scene, CacheRead.Origin.L2, policy);
                    if (result != null) {
                    if (useLocal) local.putIfCurrent(address, localRead.generation(), remote.entry(), policy, markerTtl, policy.localTtl());
                    return result;
                    }
                }
            } catch (RuntimeException failure) {
                local.clear();
                record(scene.code(), policy.mode(), "redis", "failure");
                if (!policy.allowSourceFallback()) throw failure;
            }
        }
        CacheLayer.Lookup remoteRead = remote;
        String token = address.digest() + ":" + (localRead == null ? "" : localRead.generation()) + ":" + (remoteRead == null ? "" : remoteRead.generation());
        Function<BooleanSupplier, CacheRead<V>> source = active -> {
            Instant observed = clock.instant();
            var value = Objects.requireNonNull(loader.get(), "Loader must return found/absent");
            Duration ttl = useRedis ? policy.redisTtl() : policy.localTtl();
            if (!value.found()) ttl = min(ttl, policy.negativeTtl());
            Instant hardExpiry = observed.plus(ttl);
            var result = new CacheRead<>(value.found(), value.value(), CacheRead.Origin.SOURCE, observed, hardExpiry);
            if (!active.getAsBoolean() || !clock.instant().isBefore(hardExpiry) || !value.found() && !scene.allowNegative()) return result;
            byte[] bytes = value.found() ? scene.valueCodec().encode(value.value()) : new byte[0];
            if (bytes.length > policy.maximumEntryBytes()) { record(scene.code(), policy.mode(), "admission", "oversized"); return result; }
            var entry = new CacheEntry(value.found(), bytes, observed, hardExpiry, scene.codecVersion());
            boolean admitted = !useRedis;
            if (useRedis && remoteRead != null) {
                try { admitted = redis.putIfCurrent(address, remoteRead.generation(), entry, policy, markerTtl, ttl); }
                catch (RuntimeException failure) { local.clear(); if (!policy.allowSourceFallback()) throw failure; }
            }
            if (useLocal && admitted && active.getAsBoolean()) local.putIfCurrent(address, localRead.generation(), entry, policy, markerTtl, policy.localTtl());
            return result;
        };
        // A transaction-bound JDBC loader must not move to the gateway's virtual thread executor.
        return callerThread ? source.apply(() -> true) : loads.load(token, source);
    }
    @Override public <K, V> void invalidate(CacheSceneDefinition<K, V> scene, CacheDataScope scope, K key) {
        if (!allowsSharedRead(scene)) {
            throw new IllegalStateException("Invalidate only after transaction commit");
        }
        var resolved = policies.resolve(scene.code(), scope); var policy = resolved.policy();
        var address = CacheAddress.of(environment, scene, scope, key, resolved.generation());
        Duration ttl = scene.maximumTtl().plus(loads.timeout()).plusSeconds(1);
        local.invalidate(address, policy, ttl);
        Runnable remoteInvalidation = () -> {
            try {
                if (redis != null && (policy.mode() == CacheMode.REDIS || policy.mode() == CacheMode.TIERED)) redis.invalidate(address, policy, ttl);
                invalidationPublisher.accept(address.digest());
            } catch (RuntimeException failure) {
                local.clear();
                throw failure;
            }
        };
        if (invalidationRetry == null) remoteInvalidation.run(); else invalidationRetry.execute(remoteInvalidation);
    }
    private <V> CacheRead<V> direct(Supplier<CacheLoadResult<V>> loader) {
        Instant observed = clock.instant(); var result = Objects.requireNonNull(loader.get());
        return new CacheRead<>(result.found(), result.value(), CacheRead.Origin.SOURCE, observed, observed);
    }
    private boolean valid(CacheEntry entry, CacheSceneDefinition<?, ?> scene, CachePolicy policy) {
        return entry != null && entry.codecVersion() == scene.codecVersion() && clock.instant().isBefore(entry.hardExpiresAt())
                && !entry.observedAt().isAfter(clock.instant()) && Duration.between(entry.observedAt(), entry.hardExpiresAt()).compareTo(scene.maximumTtl()) <= 0
                && entry.bytes().length <= policy.maximumEntryBytes() && (entry.found() || scene.allowNegative());
    }
    private <V> CacheRead<V> tryDecode(CacheEntry entry, CacheSceneDefinition<?, V> scene, CacheRead.Origin origin, CachePolicy policy) {
        try {
            V value = entry.found() ? Objects.requireNonNull(scene.valueCodec().decode(entry.bytes())) : null;
            return new CacheRead<>(entry.found(), value, origin, entry.observedAt(), entry.hardExpiresAt());
        } catch (RuntimeException corrupt) {
            record(scene.code(), policy.mode(), "decode", "failure");
            return null;
        }
    }
    private void record(String scene, CacheMode mode, String operation, String result) {
        try { metrics.record(scene, mode, operation, result, 0); } catch (RuntimeException ignored) { /* Observation only. */ }
    }
    private static Duration min(Duration a, Duration b) { return a.compareTo(b) <= 0 ? a : b; }
}
