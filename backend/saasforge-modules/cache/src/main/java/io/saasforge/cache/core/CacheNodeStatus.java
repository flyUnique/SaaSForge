package io.saasforge.cache.core;

import java.time.Instant;
import java.util.Map;

public record CacheNodeStatus(String nodeId, Instant observedAt, Instant verifiedAt, boolean initialized, boolean unsafe,
                              String failureCode, Map<String, Long> appliedRevisions) {
    public CacheNodeStatus { appliedRevisions = Map.copyOf(appliedRevisions); }
    public static String scopeKey(CachePolicyScope scope) { return scope.appId() == null ? "GLOBAL" : "APP:" + scope.appId(); }
}
