package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataRevisionLifecycleProvider;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

public final class CachePolicyRevisionLifecycleProvider implements MetadataRevisionLifecycleProvider {
    private final CachePolicyRepository repository;
    private final CachePolicyMetadataAccessPolicy access;
    public CachePolicyRevisionLifecycleProvider(CachePolicyRepository repository, CachePolicyMetadataAccessPolicy access) {
        this.repository = repository; this.access = access;
    }
    @Override public String resourceType() { return "CACHE_POLICY"; }
    @Override public List<MetadataRevision> decorate(SecurityContext context, MetadataIdentity identity, List<MetadataRevision> revisions) {
        access.requireRead(context, identity);
        var publication = repository.findPublication(CachePolicyScope.from(context, identity.scope()), identity.resourceKey()).orElse(null);
        return revisions.stream().map(row -> {
            boolean draft = publication != null && Objects.equals(publication.draftRevisionId(), row.id());
            boolean published = publication != null && Objects.equals(publication.publishedRevisionId(), row.id());
            String lifecycle = draft ? "DRAFT" : published ? row.operation() == MetadataOperation.DELETE ? "DELETED" : "PUBLISHED" : "HISTORICAL";
            return new MetadataRevision(row.id(), row.identity(), row.versionNo(), row.predecessorId(), row.operation(), row.snapshot(),
                    row.restoredFromRevisionId(), row.changedBy(), row.entryAppId(), row.entryTenantId(), row.changedAt(), lifecycle,
                    published && row.operation() != MetadataOperation.DELETE, row.contentRevision(), row.restoreUnavailableReason());
        }).toList();
    }
}
