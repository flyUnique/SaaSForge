package io.saasforge.cache.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CachePolicyPublication;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

public final class MybatisCachePolicyRepository implements CachePolicyRepository {
    private final CachePolicyMapper policies;
    private final CachePolicyScopeRevisionMapper revisions;
    private final MetadataPublicationHeadRepository publications;
    public MybatisCachePolicyRepository(CachePolicyMapper policies, CachePolicyScopeRevisionMapper revisions, MetadataPublicationHeadRepository publications) {
        this.policies = policies; this.revisions = revisions; this.publications = publications;
    }
    @Override public Optional<CachePolicyRecord> findApp(Long appId, String scene) { requireApp(appId); return Optional.ofNullable(policies.findApp(appId, scene)).map(CachePolicyEntity::toDomain); }
    @Override public Optional<CachePolicyRecord> findGlobal(String scene) { return Optional.ofNullable(policies.findGlobal(scene)).map(CachePolicyEntity::toDomain); }
    @Override public List<CachePolicyRecord> listApp(Long appId) { requireApp(appId); return policies.listApp(appId).stream().map(CachePolicyEntity::toDomain).toList(); }
    @Override public List<CachePolicyRecord> listGlobal() { return policies.listGlobal().stream().map(CachePolicyEntity::toDomain).toList(); }
    @Override public long lockScope(CachePolicyScope scope) { MetadataWriteTransaction.requireWriteTransaction(); revisions.ensure(MybatisPlusIdGenerator.nextId(), scope); return revisions.lock(scope); }
    @Override public void save(CachePolicyRecord record, long expectedVersion) {
        MetadataWriteTransaction.requireWriteTransaction();
        if (expectedVersion == 0) policies.insert(CachePolicyEntity.from(record));
        else requireUpdated(policies.update(CachePolicyEntity.from(record), expectedVersion));
    }
    @Override public void delete(CachePolicyRecord record) { MetadataWriteTransaction.requireWriteTransaction(); requireUpdated(policies.delete(CachePolicyEntity.from(record), record.versionNo())); }
    @Override public void advance(CachePolicyScope scope, long revision, Long metadataId, Instant at) { MetadataWriteTransaction.requireWriteTransaction(); requireUpdated(revisions.advance(scope, revision, metadataId, at)); }
    @Override public List<CachePolicyRecord> scanPlatformPolicies(int limit) {
        var rows = policies.scanPlatformPolicies(limit + 1); if (rows.size() > limit) throw new IllegalStateException("Cache policy catalog limit exceeded");
        return rows.stream().map(CachePolicyEntity::toDomain).toList();
    }
    @Override public Map<CachePolicyScope, Long> scanPlatformRevisions(int limit) {
        var rows = revisions.scanPlatformRevisions(limit + 1); if (rows.size() > limit) throw new IllegalStateException("Cache scope catalog limit exceeded");
        return rows.stream().collect(Collectors.toUnmodifiableMap(row -> new CachePolicyScope(MetadataScope.valueOf(row.metadataScope()), row.appId()), CachePolicyScopeRevisionEntity::revision));
    }
    @Override public Optional<CachePolicyPublication> findPublication(CachePolicyScope scope, String scene) {
        return publications.find(scope.identity(scene)).map(MybatisCachePolicyRepository::publication);
    }
    @Override public List<CachePolicyPublication> listPublications(CachePolicyScope scope, List<String> sceneCodes) {
        var identities = sceneCodes.stream().distinct().map(scope::identity).toList();
        var result = new ArrayList<CachePolicyPublication>();
        for (int start = 0; start < identities.size(); start += 100) {
            publications.findAll(identities.subList(start, Math.min(start + 100, identities.size())))
                    .stream().map(MybatisCachePolicyRepository::publication).forEach(result::add);
        }
        return List.copyOf(result);
    }
    @Override public void stage(CachePolicyPublication publication, long expectedVersion) {
        publications.stage(head(publication), expectedVersion);
    }
    @Override public void publish(CachePolicyPublication publication, Long revisionId, long expectedVersion, Long actorId, Instant at) {
        publications.publish(head(publication), revisionId, expectedVersion, actorId, at);
    }
    private static MetadataPublicationHead head(CachePolicyPublication row) {
        return new MetadataPublicationHead(row.id(), row.scope().identity(row.sceneCode()), row.draftRevisionId(), row.publishedRevisionId(), row.versionNo());
    }
    private static CachePolicyPublication publication(MetadataPublicationHead row) {
        return new CachePolicyPublication(row.id(), new CachePolicyScope(row.identity().scope(), row.identity().appId()),
                row.identity().resourceKey(), row.draftRevisionId(), row.publishedRevisionId(), row.versionNo());
    }
    private static void requireUpdated(int rows) { if (rows != 1) throw new ApplicationException(ErrorType.CONFLICT, "CACHE_POLICY_VERSION_CONFLICT", "Cache policy changed"); }
    private static void requireApp(Long appId) { if (appId == null || appId <= 0) throw new IllegalArgumentException("Positive appId required"); }
}
