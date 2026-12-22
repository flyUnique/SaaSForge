package io.saasforge.usage.port;

import io.saasforge.usage.UsageCompletion;
import io.saasforge.usage.UsageRecord;
import java.time.Instant;
import java.util.List;

/** Internal persistence boundary; callers use the transactional common recorder. */
public interface UsageStore {
    void append(UsageRecord record);
    boolean complete(Long sourceAppId, Long tenantId, Long recordId, UsageCompletion completion);
    boolean hasLegalHold(Long sourceAppId, Long tenantId, String sourceType, String resourceType, List<String> resourceIds);
    /** Locks the scoped usage facts; parent cleanup must hold its parent lock and use the same write transaction. */
    List<String> findRetainedResourceIds(Long sourceAppId, Long tenantId, String sourceType, String resourceType,
            List<String> resourceIds, Instant cutoff);
    long deleteByResources(Long sourceAppId, Long tenantId, String sourceType, String resourceType, List<String> resourceIds, Instant cutoff);
}
