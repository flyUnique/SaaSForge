package io.saasforge.cache.port;

import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheEntry;
import io.saasforge.cache.core.CachePolicy;
import java.time.Duration;

public interface CacheLayer {
    record Lookup(String generation, CacheEntry entry) { }
    Lookup read(CacheAddress address, CachePolicy policy, Duration markerTtl);
    boolean putIfCurrent(CacheAddress address, String generation, CacheEntry entry, CachePolicy policy, Duration markerTtl, Duration ttl);
    void invalidate(CacheAddress address, CachePolicy policy, Duration markerTtl);
    void clear();
}
