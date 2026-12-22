package io.saasforge.bi.adapter.cache.caffeine;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import io.saasforge.bi.application.port.BiCacheLookupResult;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiQueryCacheKey;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class CaffeineBiQueryCache implements BiQueryCache {

    private final Cache<BiQueryCacheKey, BiDatasetQueryResult> cache;
    private final ConcurrentHashMap<BiQueryCacheKey, CompletableFuture<BiCacheLookupResult>>
            inFlight = new ConcurrentHashMap<>();
    private final long maximumEntryBytes;
    private final int maximumEntryCells;

    public CaffeineBiQueryCache(
            long maximumBytes,
            long maximumEntryBytes,
            int maximumEntryCells
    ) {
        this(maximumBytes, maximumEntryBytes, maximumEntryCells, Ticker.systemTicker());
    }

    public CaffeineBiQueryCache(
            long maximumBytes,
            long maximumEntryBytes,
            int maximumEntryCells,
            Ticker ticker
    ) {
        if (maximumBytes <= 0L) {
            throw new IllegalArgumentException("maximumBytes must be positive");
        }
        if (maximumEntryBytes <= 0L) {
            throw new IllegalArgumentException("maximumEntryBytes must be positive");
        }
        if (maximumEntryCells <= 0) {
            throw new IllegalArgumentException("maximumEntryCells must be positive");
        }
        this.maximumEntryBytes = maximumEntryBytes;
        this.maximumEntryCells = maximumEntryCells;
        this.cache = Caffeine.newBuilder()
                .maximumWeight(maximumBytes)
                .weigher((BiQueryCacheKey key, BiDatasetQueryResult result) ->
                        BiCacheWeight.weigh(result))
                .expireAfter(new KeyExpiry())
                .ticker(Objects.requireNonNull(ticker, "ticker"))
                .build();
    }

    @Override
    public Optional<BiDatasetQueryResult> get(BiQueryCacheKey key) {
        return Optional.ofNullable(cache.getIfPresent(Objects.requireNonNull(key, "key")));
    }

    @Override
    public BiCacheLookupResult getOrLoad(
            BiQueryCacheKey key,
            boolean forceRefresh,
            Supplier<BiDatasetQueryResult> loader
    ) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        if (!forceRefresh) {
            BiDatasetQueryResult present = cache.getIfPresent(key);
            if (present != null) {
                return BiCacheLookupResult.of(present, true);
            }
        }
        CompletableFuture<BiCacheLookupResult> created = new CompletableFuture<>();
        CompletableFuture<BiCacheLookupResult> existing = inFlight.putIfAbsent(key, created);
        if (existing != null) {
            return join(existing);
        }
        try {
            if (!forceRefresh) {
                BiDatasetQueryResult present = cache.getIfPresent(key);
                if (present != null) {
                    BiCacheLookupResult result = BiCacheLookupResult.of(present, true);
                    created.complete(result);
                    return result;
                }
            }
            BiDatasetQueryResult loaded = loader.get();
            BiCacheLookupResult result = admit(key, loaded)
                    ? BiCacheLookupResult.of(loaded, false)
                    : BiCacheLookupResult.skipped(loaded);
            created.complete(result);
            return result;
        } catch (RuntimeException | Error exception) {
            created.completeExceptionally(exception);
            throw exception;
        } finally {
            inFlight.remove(key, created);
        }
    }

    @Override
    public void invalidateQueryVersion(Long queryVersionId) {
        Objects.requireNonNull(queryVersionId, "queryVersionId");
        cache.asMap().keySet().removeIf(key -> queryVersionId.equals(key.queryVersionId()));
    }

    void cleanUp() {
        cache.cleanUp();
    }

    private boolean admit(BiQueryCacheKey key, BiDatasetQueryResult loaded) {
        int weight = BiCacheWeight.weigh(loaded);
        if (weight > maximumEntryBytes || BiCacheWeight.cellCount(loaded) > maximumEntryCells) {
            return false;
        }
        cache.put(key, loaded);
        return true;
    }

    private static BiCacheLookupResult join(CompletableFuture<BiCacheLookupResult> future) {
        try {
            return future.join();
        } catch (CompletionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw exception;
        }
    }

    private static final class KeyExpiry implements Expiry<BiQueryCacheKey, BiDatasetQueryResult> {

        @Override
        public long expireAfterCreate(
                BiQueryCacheKey key,
                BiDatasetQueryResult value,
                long currentTime
        ) {
            return TimeUnit.SECONDS.toNanos(key.ttlSeconds());
        }

        @Override
        public long expireAfterUpdate(
                BiQueryCacheKey key,
                BiDatasetQueryResult value,
                long currentTime,
                long currentDuration
        ) {
            return TimeUnit.SECONDS.toNanos(key.ttlSeconds());
        }

        @Override
        public long expireAfterRead(
                BiQueryCacheKey key,
                BiDatasetQueryResult value,
                long currentTime,
                long currentDuration
        ) {
            return currentDuration;
        }
    }
}
