package io.saasforge.cache.adapter.redis;

import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheEntry;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.port.CacheLayer;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

public final class RedisCacheLayer implements CacheLayer {
    private final RedissonClient redis;
    private final Clock clock;
    private final RedisCacheEnvelopeCodec codec = new RedisCacheEnvelopeCodec();
    public RedisCacheLayer(RedissonClient redis, Clock clock) { this.redis = redis; this.clock = clock; }
    @Override public Lookup read(CacheAddress address, CachePolicy policy, Duration markerTtl) {
        List<String> values = redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, RedisGenerationScripts.READ,
                RScript.ReturnType.MULTI, keys(address), UUID.randomUUID().toString(), markerTtl.toMillis(), RedisCacheEnvelopeCodec.MAX_ENVELOPE_BYTES);
        CacheEntry entry = null;
        if (!values.get(1).isEmpty()) {
            try { entry = codec.decode(values.get(1)); }
            catch (RuntimeException corrupt) { entry = null; }
        }
        return new Lookup(values.get(0), entry);
    }
    @Override public boolean putIfCurrent(CacheAddress address, String generation, CacheEntry entry, CachePolicy policy, Duration markerTtl, Duration ttl) {
        long remaining = Math.min(ttl.toMillis(), Duration.between(clock.instant(), entry.hardExpiresAt()).toMillis());
        if (remaining <= 0) return false;
        Long stored = redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, RedisGenerationScripts.PUT,
                RScript.ReturnType.INTEGER, keys(address), generation, codec.encode(entry), remaining, Math.max(markerTtl.toMillis(), remaining));
        return stored == 1L;
    }
    @Override public void invalidate(CacheAddress address, CachePolicy policy, Duration markerTtl) {
        redis.getScript(StringCodec.INSTANCE).eval(RScript.Mode.READ_WRITE, RedisGenerationScripts.INVALIDATE,
                RScript.ReturnType.INTEGER, keys(address), UUID.randomUUID().toString(), markerTtl.toMillis());
    }
    @Override public void clear() { throw new UnsupportedOperationException("Redis namespaces retire through policy generations and bounded TTL"); }
    private List<Object> keys(CacheAddress address) { return List.of(RedisCacheKeyCodec.generation(address), RedisCacheKeyCodec.data(address)); }
}
