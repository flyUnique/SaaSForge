package io.saasforge.cache.adapter.persistence.mybatis;

import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.metadata.MetadataScope;
import java.time.Duration;
import java.time.Instant;

public record CachePolicyEntity(Long id, String metadataScope, Long appId, String sceneCode, String mode,
        long localTtlMs, long redisTtlMs, long negativeTtlMs, int maximumEntries, long maximumWeightBytes,
        int maximumEntryBytes, boolean allowSourceFallback, long versionNo, Long createdBy, Instant createdAt,
        Long updatedBy, Instant updatedAt) {
    public CachePolicyRecord toDomain() {
        return new CachePolicyRecord(id, new CachePolicyScope(MetadataScope.valueOf(metadataScope), appId), sceneCode,
                new CachePolicy(CacheMode.valueOf(mode), Duration.ofMillis(localTtlMs), Duration.ofMillis(redisTtlMs), Duration.ofMillis(negativeTtlMs), maximumEntries, maximumWeightBytes, maximumEntryBytes, allowSourceFallback),
                versionNo, createdBy, createdAt, updatedBy, updatedAt);
    }
    public static CachePolicyEntity from(CachePolicyRecord record) {
        var p = record.policy();
        return new CachePolicyEntity(record.id(), record.scope().scope().name(), record.scope().appId(), record.sceneCode(), p.mode().name(),
                p.localTtl().toMillis(), p.redisTtl().toMillis(), p.negativeTtl().toMillis(), p.maximumEntries(), p.maximumWeightBytes(), p.maximumEntryBytes(), p.allowSourceFallback(),
                record.versionNo(), record.createdBy(), record.createdAt(), record.updatedBy(), record.updatedAt());
    }
}
