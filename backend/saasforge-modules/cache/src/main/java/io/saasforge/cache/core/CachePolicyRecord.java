package io.saasforge.cache.core;

import java.time.Instant;

public record CachePolicyRecord(Long id, CachePolicyScope scope, String sceneCode, CachePolicy policy, long versionNo,
                                Long createdBy, Instant createdAt, Long updatedBy, Instant updatedAt) { }
