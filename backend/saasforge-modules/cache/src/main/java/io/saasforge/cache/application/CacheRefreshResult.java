package io.saasforge.cache.application;

import io.saasforge.cache.core.CachePolicyScope;
import java.time.Instant;
import java.util.Map;

public record CacheRefreshResult(boolean successful, Map<CachePolicyScope, Long> appliedRevisions, Instant verifiedAt, String failureCode) {
    public CacheRefreshResult { appliedRevisions = Map.copyOf(appliedRevisions); }
}
