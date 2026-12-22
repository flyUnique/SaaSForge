package io.saasforge.metadatachange.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import io.saasforge.metadatachange.core.MetadataContentReference;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class MybatisMetadataRevisionRepository implements MetadataRevisionRepository {
    private final MetadataResourceHeadMapper heads;
    private final MetadataRevisionMapper revisions;
    private final MetadataSnapshotCache cache;
    public MybatisMetadataRevisionRepository(MetadataResourceHeadMapper heads, MetadataRevisionMapper revisions, MetadataSnapshotCache cache) {
        this.heads = heads; this.revisions = revisions; this.cache = java.util.Objects.requireNonNull(cache, "cache");
    }
    @Override public MetadataRevision appendInCurrentTransaction(MetadataRevision revision, long expectedVersion) {
        MetadataWriteTransaction.requireWriteTransaction();
        var identity = revision.identity();
        MetadataResourceHeadEntity head = switch (identity.scope()) {
            case APP -> {
                heads.ensureApp(MybatisPlusIdGenerator.nextId(), identity.appId(), identity.resourceType(), identity.resourceKey());
                yield heads.lockApp(identity.appId(), identity.resourceType(), identity.resourceKey());
            }
            case TENANT -> {
                heads.ensureTenant(MybatisPlusIdGenerator.nextId(), identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey());
                yield heads.lockTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey());
            }
            case GLOBAL -> {
                heads.ensureGlobal(MybatisPlusIdGenerator.nextId(), identity.resourceType(), identity.resourceKey());
                yield heads.lockGlobal(identity.resourceType(), identity.resourceKey());
            }
        };
        if (head.versionNo() != expectedVersion || revision.versionNo() != Math.addExact(expectedVersion, 1)) {
            throw new ApplicationException(ErrorType.CONFLICT, "METADATA_VERSION_CONFLICT", "Metadata version changed");
        }
        boolean exists = head.currentRevisionId() != null && find(identity, head.currentRevisionId())
                .orElseThrow().operation() != MetadataOperation.DELETE;
        if ((revision.operation() == MetadataOperation.CREATE && exists)
                || ((revision.operation() == MetadataOperation.UPDATE || revision.operation() == MetadataOperation.DELETE) && !exists)) {
            throw new ApplicationException(ErrorType.CONFLICT, "METADATA_OPERATION_CONFLICT", "Metadata operation does not match current state");
        }
        var appended = new MetadataRevision(revision.id(), identity, revision.versionNo(), head.currentRevisionId(), revision.operation(), revision.snapshot(), revision.restoredFromRevisionId(), revision.changedBy(), revision.entryAppId(), revision.entryTenantId(), revision.changedAt(), null, null, String.valueOf(revision.id()), null);
        revisions.insert(head.id(), appended);
        if (heads.advance(head.id(), appended.versionNo(), appended.id()) != 1) throw new IllegalStateException("Metadata head missing");
        return appended;
    }
    @Override public long currentAppVersion(Long appId, String type, String key) { requireApp(appId); return zero(heads.currentAppVersion(appId, type, key)); }
    @Override public long currentTenantVersion(Long appId, Long tenantId, String type, String key) { requireTenant(appId, tenantId); return zero(heads.currentTenantVersion(appId, tenantId, type, key)); }
    @Override public long currentGlobalVersion(String type, String key) { return zero(heads.currentGlobalVersion(type, key)); }
    @Override public Optional<MetadataRevision> findApp(Long appId, String type, String key, Long id) { requireApp(appId); return Optional.ofNullable(revisions.findAppReference(appId, type, key, id)).map(this::content); }
    @Override public Optional<MetadataRevision> findTenant(Long appId, Long tenantId, String type, String key, Long id) { requireTenant(appId, tenantId); return Optional.ofNullable(revisions.findTenantReference(appId, tenantId, type, key, id)).map(this::content); }
    @Override public Optional<MetadataRevision> findGlobal(String type, String key, Long id) { return Optional.ofNullable(revisions.findGlobalReference(type, key, id)).map(this::content); }
    @Override public Optional<MetadataRevision> findAppVersion(Long appId, String type, String key, long version) { requireApp(appId); requireVersion(version); return Optional.ofNullable(revisions.findAppVersion(appId, type, key, version)).map(this::content); }
    @Override public Optional<MetadataRevision> findTenantVersion(Long appId, Long tenantId, String type, String key, long version) { requireTenant(appId, tenantId); requireVersion(version); return Optional.ofNullable(revisions.findTenantVersion(appId, tenantId, type, key, version)).map(this::content); }
    @Override public Optional<MetadataRevision> findGlobalVersion(String type, String key, long version) { requireVersion(version); return Optional.ofNullable(revisions.findGlobalVersion(type, key, version)).map(this::content); }
    private static void requireVersion(long version) { if (version <= 0) throw new IllegalArgumentException("METADATA_OWNED_SOURCE_VERSION_REQUIRED"); }
    @Override public MetadataRevisionPage listApp(Long appId, String type, String key, int offset, int limit) { requireApp(appId); return new MetadataRevisionPage(contentPage(revisions.listAppReferences(appId, type, key, offset, limit)), revisions.countApp(appId, type, key)); }
    @Override public MetadataRevisionPage listTenant(Long appId, Long tenantId, String type, String key, int offset, int limit) { requireTenant(appId, tenantId); return new MetadataRevisionPage(contentPage(revisions.listTenantReferences(appId, tenantId, type, key, offset, limit)), revisions.countTenant(appId, tenantId, type, key)); }
    @Override public MetadataRevisionPage listGlobal(String type, String key, int offset, int limit) { return new MetadataRevisionPage(contentPage(revisions.listGlobalReferences(type, key, offset, limit)), revisions.countGlobal(type, key)); }
    private List<MetadataRevision> contentPage(List<MetadataRevisionEntity> rows) {
        if (rows.isEmpty()) return List.of();
        if (rows.size() > 100) throw new IllegalArgumentException("Metadata page exceeds limit");
        var first = rows.getFirst();
        var identity = new MetadataIdentity(MetadataScope.valueOf(first.metadataScope()), first.appId(), first.tenantId(), first.resourceType(), first.resourceKey());
        var ids = rows.stream().filter(row -> row.schemaVersion() != null).map(MetadataRevisionEntity::id).toList();
        Supplier<Map<Long, MetadataRevisionEntity>> bodies = new Supplier<>() {
            private Map<Long, MetadataRevisionEntity> loaded;
            @Override public synchronized Map<Long, MetadataRevisionEntity> get() {
                if (loaded == null) loaded = revisions.findExactBodies(identity, ids).stream()
                        .collect(Collectors.toUnmodifiableMap(MetadataRevisionEntity::id, row -> row));
                return loaded;
            }
        };
        return rows.stream().map(row -> content(row, () -> bodies.get().get(row.id()))).toList();
    }
    private MetadataRevision content(MetadataRevisionEntity row) {
        return content(row, () -> switch (MetadataScope.valueOf(row.metadataScope())) {
            case APP -> revisions.findApp(row.appId(), row.resourceType(), row.resourceKey(), row.id());
            case TENANT -> revisions.findTenant(row.appId(), row.tenantId(), row.resourceType(), row.resourceKey(), row.id());
            case GLOBAL -> revisions.findGlobal(row.resourceType(), row.resourceKey(), row.id());
        });
    }
    private MetadataRevision content(MetadataRevisionEntity row, Supplier<MetadataRevisionEntity> loader) {
        if (row.schemaVersion() == null) return row.toDomain(null);
        var identity = new MetadataIdentity(MetadataScope.valueOf(row.metadataScope()), row.appId(), row.tenantId(), row.resourceType(), row.resourceKey());
        var reference = new MetadataContentReference(identity, row.id(), row.id().toString(), row.schemaVersion(), row.digest(), null);
        var snapshot = cache.load(reference, () -> {
            var body = loader.get();
            if (body == null) return null;
            var exact = body.toDomain();
            if (!identity.equals(exact.identity()) || !row.id().equals(exact.id())) {
                throw new IllegalStateException("Metadata content owner mismatch");
            }
            reference.requireMatches(exact.snapshot());
            return exact.snapshot();
        });
        reference.requireMatches(snapshot);
        return row.toDomain(snapshot);
    }
    private Optional<MetadataRevision> find(MetadataIdentity identity, Long id) {
        return switch (identity.scope()) {
            case APP -> findApp(identity.appId(), identity.resourceType(), identity.resourceKey(), id);
            case TENANT -> findTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), id);
            case GLOBAL -> findGlobal(identity.resourceType(), identity.resourceKey(), id);
        };
    }
    private static void requireTenant(Long appId, Long tenantId) {
        requireApp(appId);
        if (tenantId == null || tenantId <= 0) throw new IllegalArgumentException("Positive tenantId required");
    }
    private static long zero(Long value) { return value == null ? 0 : value; }
    private static void requireApp(Long appId) { if (appId == null || appId <= 0) throw new IllegalArgumentException("Positive appId required"); }
}
