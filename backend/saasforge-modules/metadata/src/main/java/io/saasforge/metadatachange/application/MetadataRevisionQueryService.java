package io.saasforge.metadatachange.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionDetail;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataRevisionLifecycleProvider;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class MetadataRevisionQueryService implements MetadataRevisionReader {
    private final MetadataRevisionRepository repository;
    private final MetadataResourceRegistry registry;
    private final MetadataSnapshotCodec codec;
    private final Map<String, MetadataRevisionLifecycleProvider> lifecycles;
    public MetadataRevisionQueryService(MetadataRevisionRepository repository, MetadataResourceRegistry registry, MetadataSnapshotCodec codec,
            List<MetadataRevisionLifecycleProvider> lifecycleProviders) {
        this.repository = repository; this.registry = registry; this.codec = codec;
        var index = new LinkedHashMap<String, MetadataRevisionLifecycleProvider>();
        for (var provider : lifecycleProviders) {
            if (provider.resourceType() == null || provider.resourceType().isBlank()
                    || index.putIfAbsent(provider.resourceType(), provider) != null) {
                throw new IllegalArgumentException("Duplicate or invalid metadata lifecycle provider");
            }
        }
        this.lifecycles = Map.copyOf(index);
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        authorize(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var provider = registry.nativeProvider(identity.resourceType());
        if (provider.isPresent()) {
            var revision = provider.get().get(context, identity, revisionId);
            requireIdentity(identity, revision);
            if (!revisionId.equals(revision.id())) throw new IllegalStateException("Native version ID mismatch");
            return revision;
        }
        var stored = (switch (identity.scope()) {
            case APP -> repository.findApp(identity.appId(), identity.resourceType(), identity.resourceKey(), revisionId);
            case TENANT -> repository.findTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), revisionId);
            case GLOBAL -> repository.findGlobal(identity.resourceType(), identity.resourceKey(), revisionId);
        })
                .orElseThrow(() -> new ApplicationException(ErrorType.NOT_FOUND, "METADATA_REVISION_NOT_FOUND", "Metadata revision not found"));
        return decorate(context, identity, List.of(stored)).getFirst();
    }
    @Override public MetadataRevisionDetail getDetail(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        var revision = get(context, identity, revisionId);
        var head = list(context, identity, 1, 1);
        return new MetadataRevisionDetail(revision, head.currentRevisionId());
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        authorize(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var page = readPage(context, identity, pageNo, pageSize, offset);
        var head = pageNo == 1 ? page : readPage(context, identity, 1, 1, 0);
        if (head.total() != page.total() || head.items().isEmpty() && head.total() != 0) {
            throw new IllegalStateException("Metadata page and history head disagree");
        }
        Long currentRevisionId = head.items().isEmpty() ? null : head.items().getFirst().id();
        return new MetadataRevisionPage(decorate(context, identity, page.items()), page.total(), currentRevisionId);
    }
    private MetadataRevisionPage readPage(SecurityContext context, MetadataIdentity identity, int pageNo,
            int pageSize, int offset) {
        var provider = registry.nativeProvider(identity.resourceType());
        var page = provider.isPresent() ? provider.get().list(context, identity, pageNo, pageSize)
                : switch (identity.scope()) {
                    case APP -> repository.listApp(identity.appId(), identity.resourceType(), identity.resourceKey(), offset, pageSize);
                    case TENANT -> repository.listTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), offset, pageSize);
                    case GLOBAL -> repository.listGlobal(identity.resourceType(), identity.resourceKey(), offset, pageSize);
                };
        if (page == null || page.total() < 0 || page.items().size() > pageSize) {
            throw new IllegalStateException("Invalid metadata page");
        }
        page.items().forEach(revision -> requireIdentity(identity, revision));
        return page;
    }
    @Override public MetadataComparison compare(SecurityContext context, MetadataIdentity identity, Long leftId, Long rightId) {
        var left = get(context, identity, leftId); var right = get(context, identity, rightId);
        boolean compatible = left.snapshot() == null || right.snapshot() == null
                || left.snapshot().schemaVersion() == right.snapshot().schemaVersion();
        var comparisonCodec = registry.nativeProvider(identity.resourceType())
                .map(provider -> new MetadataSnapshotCodec(provider.maximumSnapshotBytes())).orElse(codec);
        return new MetadataComparison(leftId, rightId, compatible, comparisonCodec.differences(
                left.snapshot() == null ? null : left.snapshot().canonicalJson(),
                right.snapshot() == null ? null : right.snapshot().canonicalJson()));
    }
    private static void requireIdentity(MetadataIdentity identity, MetadataRevision revision) {
        if (revision == null || !identity.equals(revision.identity())) {
            throw new IllegalStateException("Native version identity mismatch");
        }
    }
    private List<MetadataRevision> decorate(SecurityContext context, MetadataIdentity identity, List<MetadataRevision> revisions) {
        var provider = lifecycles.get(identity.resourceType());
        if (provider == null || revisions.isEmpty() || registry.nativeProvider(identity.resourceType()).isPresent()) return revisions;
        var decorated = provider.decorate(context, identity, revisions);
        if (decorated == null || decorated.size() != revisions.size()) throw new IllegalStateException("Invalid metadata lifecycle projection");
        for (int index = 0; index < revisions.size(); index++) {
            var original = revisions.get(index);
            var projected = decorated.get(index);
            if (projected == null || !new MetadataRevision(original.id(), original.identity(), original.versionNo(), original.predecessorId(),
                    original.operation(), original.snapshot(), original.restoredFromRevisionId(), original.changedBy(), original.entryAppId(),
                    original.entryTenantId(), original.changedAt(), projected.lifecycle(), projected.effective(), original.contentRevision(),
                    original.restoreUnavailableReason()).equals(projected)) {
                throw new IllegalStateException("Metadata lifecycle projection changed authoritative content");
            }
        }
        return List.copyOf(decorated);
    }
    private void authorize(SecurityContext context, MetadataIdentity identity) {
        MetadataAccess.requireContext(context, identity);
        var provider = registry.nativeProvider(identity.resourceType());
        if (provider.isPresent()) provider.get().requireRead(context, identity);
        else registry.policy(identity.resourceType()).requireRead(context, identity);
    }
}
