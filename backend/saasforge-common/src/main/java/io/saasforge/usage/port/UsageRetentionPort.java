package io.saasforge.usage.port;
import java.time.Instant;
import java.util.List;
/** Parent retention owns eligibility and must coordinate cleanup in the same write transaction. */
public interface UsageRetentionPort {
    boolean hasLegalHold(Long sourceAppId, Long tenantId, String sourceType, String resourceType, List<String> resourceIds);
    /** Locks the scoped usage facts; parent cleanup must hold its parent lock and use the same write transaction. */
    List<String> findRetainedResourceIds(Long sourceAppId, Long tenantId, String sourceType, String resourceType,
            List<String> resourceIds, Instant cutoff);
    long deleteByResources(Long sourceAppId, Long tenantId, String sourceType, String resourceType,
            List<String> resourceIds, Instant cutoff);
}
