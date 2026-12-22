package io.saasforge.cache.adapter.redis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.core.CacheAddress;
import io.saasforge.cache.core.CacheNodeStatus;
import io.saasforge.cache.port.CacheNodeStatusStore;
import org.redisson.api.RMapCache;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class RedisCacheNodeStatusStore implements CacheNodeStatusStore {
    private final RMapCache<String, String> map;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final Clock clock;
    private final Duration ttl;
    public RedisCacheNodeStatusStore(RedissonClient redis, String environment, Clock clock, Duration ttl) {
        this.map = redis.getMapCache("saasforge:cache:nodes:" + CacheAddress.hash(environment), StringCodec.INSTANCE); this.clock = clock; this.ttl = ttl;
    }
    @Override public void write(CacheNodeStatus status) {
        try { map.put(status.nodeId(), json.writeValueAsString(status), ttl.toMillis(), TimeUnit.MILLISECONDS); }
        catch (tools.jackson.core.JacksonException ex) { throw new IllegalArgumentException("Invalid node status", ex); }
    }
    @Override public List<CacheNodeStatus> readFresh() {
        List<CacheNodeStatus> result = new ArrayList<>(); int inspected = 0;
        for (var row : map.entrySet(64)) {
            if (++inspected > 256) break;
            if (row.getValue().length() > 524288) continue;
            try {
                var status = json.readValue(row.getValue(), CacheNodeStatus.class);
                if (status.nodeId().equals(row.getKey()) && !status.observedAt().isAfter(clock.instant()) && clock.instant().isBefore(status.observedAt().plus(ttl))) result.add(status);
            } catch (RuntimeException ignored) { /* Corrupt observations are UNKNOWN, never proof of application. */ }
        }
        return List.copyOf(result);
    }
}
