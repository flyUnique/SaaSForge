package io.saasforge.cache.adapter.caffeine;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheEntry;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.port.CacheLayer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public final class CaffeineCacheLayer implements CacheLayer {
    private final Clock clock;
    private final Cache<CacheAddress, State> cache;
    private final Map<String, Group> groups = new HashMap<>();
    private record State(String token, CacheEntry entry, Instant markerExpiresAt, Instant localExpiresAt) {
        int weight() { return entry == null ? 256 : entry.weight(); }
    }
    private static final class Group {
        final LinkedHashMap<CacheAddress, State> states = new LinkedHashMap<>(16, 0.75f, true);
        long weight;
    }
    public CaffeineCacheLayer(Clock clock, long totalWeight) {
        if (totalWeight < 256) throw new IllegalArgumentException("L1 budget too small");
        this.clock = clock;
        this.cache = Caffeine.newBuilder().maximumWeight(totalWeight)
                .recordStats().weigher((CacheAddress key, State state) -> state.weight())
                .expireAfterAccess(Duration.ofDays(1)).executor(Runnable::run)
                .removalListener((CacheAddress key, State state, RemovalCause cause) -> removed(key, state)).build();
    }
    @Override public synchronized Lookup read(CacheAddress address, CachePolicy policy, Duration markerTtl) {
        State state = cache.getIfPresent(address);
        if (state == null || !clock.instant().isBefore(state.markerExpiresAt())) {
            state = new State(UUID.randomUUID().toString(), null, clock.instant().plus(markerTtl), clock.instant());
            store(address, state, policy);
        }
        Group group = groups.get(address.group());
        if (group != null) group.states.get(address);
        CacheEntry entry = clock.instant().isBefore(state.localExpiresAt()) ? state.entry() : null;
        return new Lookup(state.token(), entry);
    }
    @Override public synchronized boolean putIfCurrent(CacheAddress address, String token, CacheEntry entry, CachePolicy policy, Duration markerTtl, Duration ttl) {
        State current = cache.getIfPresent(address);
        Instant now = clock.instant();
        if (current == null || !current.token().equals(token) || !now.isBefore(current.markerExpiresAt()) || !now.isBefore(entry.hardExpiresAt())) return false;
        Instant expires = now.plus(ttl).isBefore(entry.hardExpiresAt()) ? now.plus(ttl) : entry.hardExpiresAt();
        store(address, new State(token, entry, now.plus(markerTtl), expires), policy);
        return true;
    }
    @Override public synchronized void invalidate(CacheAddress address, CachePolicy policy, Duration markerTtl) {
        store(address, new State(UUID.randomUUID().toString(), null, clock.instant().plus(markerTtl), clock.instant()), policy);
    }
    @Override public synchronized void clear() { cache.invalidateAll(); cache.cleanUp(); groups.clear(); }
    public long estimatedSlots() { return cache.estimatedSize(); }
    public long estimatedWeight() { return cache.policy().eviction().orElseThrow().weightedSize().orElse(0); }
    public long evictionCount() { return cache.stats().evictionCount(); }
    private void store(CacheAddress address, State state, CachePolicy policy) {
        Group group = groups.computeIfAbsent(address.group(), ignored -> new Group());
        State old = group.states.put(address, state);
        group.weight += state.weight() - (old == null ? 0 : old.weight());
        cache.put(address, state);
        while (!group.states.isEmpty() && (group.states.size() > policy.maximumEntries() || group.weight > policy.maximumWeightBytes())) {
            var oldest = group.states.entrySet().iterator().next();
            group.states.remove(oldest.getKey()); group.weight -= oldest.getValue().weight();
            cache.invalidate(oldest.getKey());
        }
        if (group.states.isEmpty()) groups.remove(address.group(), group);
        cache.cleanUp();
    }
    private synchronized void removed(CacheAddress key, State state) {
        if (key == null || state == null) return;
        Group group = groups.get(key.group());
        if (group != null && group.states.get(key) == state) {
            group.states.remove(key); group.weight -= state.weight();
            if (group.states.isEmpty()) groups.remove(key.group(), group);
        }
    }
}
