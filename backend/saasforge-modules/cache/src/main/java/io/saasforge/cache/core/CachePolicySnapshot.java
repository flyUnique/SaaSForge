package io.saasforge.cache.core;

import java.time.Instant;
import java.util.Map;

public record CachePolicySnapshot(Map<CachePolicyScope, Long> revisions, Map<CachePolicyKey, CachePolicyRecord> policies,
                                  Instant verifiedAt, boolean initialized) {
    public CachePolicySnapshot { revisions = Map.copyOf(revisions); policies = Map.copyOf(policies); }
    public static CachePolicySnapshot empty() { return new CachePolicySnapshot(Map.of(), Map.of(), Instant.EPOCH, false); }
}
