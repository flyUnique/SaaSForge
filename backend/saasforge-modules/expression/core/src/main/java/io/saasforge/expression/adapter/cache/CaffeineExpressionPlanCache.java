package io.saasforge.expression.adapter.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.port.ExpressionPlanCache;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class CaffeineExpressionPlanCache implements ExpressionPlanCache {
    private final ExpressionCacheLimits limits;
    private final Semaphore residentPermits;
    private final ConcurrentHashMap<ExpressionPlanCacheKey, InFlightLoad> inFlight =
            new ConcurrentHashMap<>();
    private final ReentrantLock cacheStateLock = new ReentrantLock(true);
    private final Cache<ExpressionScopeKey, Cache<ExpressionPlanCacheKey, CompiledExpression>> scopes;
    private final int minimumEntryWeight;

    public CaffeineExpressionPlanCache(ExpressionCacheLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
        residentPermits = new Semaphore(limits.maximumEntries());
        minimumEntryWeight = Math.toIntExact(Math.min(Integer.MAX_VALUE,
                (limits.maximumWeightPerScopeBytes() + limits.maximumPlansPerScope() - 1)
                        / limits.maximumPlansPerScope()));
        scopes = Caffeine.newBuilder()
                .maximumSize(limits.maximumScopes())
                .executor(Runnable::run)
                .removalListener((ExpressionScopeKey ignored,
                                  Cache<ExpressionPlanCacheKey, CompiledExpression> cache,
                                  com.github.benmanes.caffeine.cache.RemovalCause cause) -> {
                    if (cache != null) {
                        cache.invalidateAll();
                        cache.cleanUp();
                    }
                })
                .build();
    }

    @Override
    public Optional<CompiledExpression> get(ExpressionPlanCacheKey key) {
        Objects.requireNonNull(key, "key");
        Cache<ExpressionPlanCacheKey, CompiledExpression> cache = scopes.getIfPresent(key.identity().scope());
        return cache == null ? Optional.empty() : Optional.ofNullable(cache.getIfPresent(key));
    }

    @Override
    public CompiledExpression getOrLoad(
            ExpressionPlanCacheKey key,
            Supplier<CompiledExpression> loader) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        InFlightLoad mine = new InFlightLoad();
        InFlightLoad existing;
        cacheStateLock.lock();
        try {
            Optional<CompiledExpression> cached = get(key);
            if (cached.isPresent()) {
                return cached.orElseThrow();
            }
            existing = inFlight.putIfAbsent(key, mine);
        } finally {
            cacheStateLock.unlock();
        }
        if (existing != null) {
            return join(existing.future);
        }
        try {
            CompiledExpression loaded = Objects.requireNonNull(loader.get(), "loader result");
            requireCacheableWeight(loaded);
            cacheStateLock.lock();
            try {
                if (!mine.invalidated) {
                    putIfAbsent(key, loaded);
                }
                mine.future.complete(loaded);
            } finally {
                cacheStateLock.unlock();
            }
            return loaded;
        } catch (Throwable throwable) {
            mine.future.completeExceptionally(throwable);
            throw propagate(throwable);
        } finally {
            inFlight.remove(key, mine);
        }
    }

    @Override
    public void put(ExpressionPlanCacheKey key, CompiledExpression plan) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(plan, "plan");
        requireCacheableWeight(plan);
        cacheStateLock.lock();
        try {
            putIfAbsent(key, plan);
        } finally {
            cacheStateLock.unlock();
        }
    }

    @Override
    public void invalidateIdentity(ExpressionPlanIdentity identity) {
        Objects.requireNonNull(identity, "identity");
        invalidateMatching(key -> key.identity().equals(identity));
    }

    @Override
    public void invalidateProvider(
            ExpressionProviderCoordinates coordinates,
            String profile,
            String artifact) {
        Objects.requireNonNull(coordinates, "coordinates");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(artifact, "artifact");
        invalidateMatching(key -> key.providerCode().equals(coordinates.providerCode())
                && key.providerContractVersion().equals(coordinates.providerContractVersion())
                && key.dialectVersion().equals(coordinates.dialectVersion())
                && key.securityProfileVersion().equals(profile)
                && key.engineArtifactVersion().equals(artifact));
    }

    void cleanUpForTest() {
        scopes.asMap().values().forEach(Cache::cleanUp);
        scopes.cleanUp();
        scopes.asMap().values().forEach(Cache::cleanUp);
    }

    long scopeSize(ExpressionScopeKey scope) {
        Cache<ExpressionPlanCacheKey, CompiledExpression> cache = scopes.getIfPresent(scope);
        return cache == null ? 0L : cache.estimatedSize();
    }

    long activeScopes() {
        return scopes.estimatedSize();
    }

    int totalEntries() {
        return limits.maximumEntries() - residentPermits.availablePermits();
    }

    long estimatedWeight(ExpressionScopeKey scope) {
        Cache<ExpressionPlanCacheKey, CompiledExpression> cache = scopes.getIfPresent(scope);
        if (cache == null) {
            return 0L;
        }
        return cache.policy().eviction()
                .map(eviction -> eviction.weightedSize().orElse(0L))
                .orElse(0L);
    }

    private void putIfAbsent(ExpressionPlanCacheKey key, CompiledExpression plan) {
        Cache<ExpressionPlanCacheKey, CompiledExpression> cache = scopeCache(key.identity().scope());
        if (cache.getIfPresent(key) != null) {
            return;
        }
        if (!residentPermits.tryAcquire()) {
            cleanUpForTest();
            if (!residentPermits.tryAcquire()) {
                return;
            }
        }
        CompiledExpression previous = cache.asMap().putIfAbsent(key, plan);
        if (previous != null) {
            residentPermits.release();
        } else if (scopes.getIfPresent(key.identity().scope()) != cache) {
            cache.invalidate(key);
            cache.cleanUp();
        }
        cache.cleanUp();
        scopes.cleanUp();
    }

    private Cache<ExpressionPlanCacheKey, CompiledExpression> scopeCache(ExpressionScopeKey scope) {
        return scopes.get(scope, ignored -> Caffeine.newBuilder()
                .maximumWeight(limits.maximumWeightPerScopeBytes())
                .weigher((ExpressionPlanCacheKey key, CompiledExpression plan) ->
                        Math.max(plan.estimatedWeightBytes(), minimumEntryWeight))
                .expireAfterAccess(limits.expireAfterAccess())
                .executor(Runnable::run)
                .removalListener((ExpressionPlanCacheKey key, CompiledExpression value,
                                  com.github.benmanes.caffeine.cache.RemovalCause cause) -> {
                    if (key != null && value != null) {
                        residentPermits.release();
                    }
                })
                .build());
    }

    private void requireCacheableWeight(CompiledExpression plan) {
        int weight = plan.estimatedWeightBytes();
        if (weight <= 0 || weight > limits.maximumPlanWeightBytes()) {
            throw new IllegalArgumentException(
                    "compiled expression weight must be between 1 and "
                            + limits.maximumPlanWeightBytes());
        }
    }

    private void invalidateMatching(Predicate<ExpressionPlanCacheKey> matches) {
        cacheStateLock.lock();
        try {
            inFlight.forEach((key, load) -> {
                if (matches.test(key)) {
                    load.invalidated = true;
                    inFlight.remove(key, load);
                }
            });
            scopes.asMap().values().forEach(cache ->
                    cache.asMap().keySet().removeIf(matches));
            cleanUpForTest();
        } finally {
            cacheStateLock.unlock();
        }
    }

    private static CompiledExpression join(CompletableFuture<CompiledExpression> future) {
        try {
            return future.join();
        } catch (CompletionException exception) {
            throw propagate(exception.getCause());
        }
    }

    private static RuntimeException propagate(Throwable throwable) {
        if (throwable instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (throwable instanceof Error error) {
            throw error;
        }
        return new IllegalStateException("Expression plan load failed", throwable);
    }

    private static final class InFlightLoad {
        private final CompletableFuture<CompiledExpression> future = new CompletableFuture<>();
        private volatile boolean invalidated;
    }
}
