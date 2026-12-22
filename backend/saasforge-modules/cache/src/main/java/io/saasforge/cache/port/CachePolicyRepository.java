package io.saasforge.cache.port;

import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CachePolicyPublication;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface CachePolicyRepository {
    Optional<CachePolicyRecord> findApp(Long appId, String scene);
    Optional<CachePolicyRecord> findGlobal(String scene);
    List<CachePolicyRecord> listApp(Long appId);
    List<CachePolicyRecord> listGlobal();
    long lockScope(CachePolicyScope scope);
    void save(CachePolicyRecord record, long expectedVersion);
    void delete(CachePolicyRecord record);
    void advance(CachePolicyScope scope, long currentRevision, Long metadataRevisionId, Instant at);
    /** Explicit PLATFORM internal catalog; never exposed directly as a user query. */
    List<CachePolicyRecord> scanPlatformPolicies(int limit);
    Map<CachePolicyScope, Long> scanPlatformRevisions(int limit);
    Optional<CachePolicyPublication> findPublication(CachePolicyScope scope, String scene);
    List<CachePolicyPublication> listPublications(CachePolicyScope scope, List<String> sceneCodes);
    void stage(CachePolicyPublication publication, long expectedVersion);
    void publish(CachePolicyPublication publication, Long revisionId, long expectedVersion, Long actorId, Instant at);
}
