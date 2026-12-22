package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisMetadataApplicationRepository implements MetadataApplicationRepository {
    private final MetadataApplicationMapper mapper;
    private final ObjectMapper json;

    public MybatisMetadataApplicationRepository(MetadataApplicationMapper mapper, ObjectMapper json) {
        this.mapper = Objects.requireNonNull(mapper);
        this.json = Objects.requireNonNull(json).rebuild()
                .addModule(new io.saasforge.metadata.json.NativeMetadataRevisionJsonModule()).build();
    }

    @Override
    public void lockRequest(ReleaseAccess access, String key) { requireTransaction(); mapper.lockRequest(access.appId(), access.operationTenantId(), key); }

    @Override
    public void lockResource(ReleaseAccess access, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey key) {
        requireTransaction(); Objects.requireNonNull(access); Objects.requireNonNull(key);
        if(key.owner().appId()!=null && !key.owner().appId().equals(access.appId()))
            throw new IllegalArgumentException("METADATA_APPLICATION_RESOURCE_SCOPE_DENIED");
        String identity=io.saasforge.common.crypto.Sha256Digests.framed("metadata-application-resource-v2",
                key.resourceType(),key.owner().scope().name(),
                key.owner().appId()==null?"GLOBAL":key.owner().appId().toString(),
                key.owner().tenantId()==null?"NO_TENANT":key.owner().tenantId().toString(),key.resourceCode());
        mapper.lockResource(identity);
    }

    @Override
    public void lockInstallation(ReleaseAccess access, Long id) {
        requireTransaction();
        if (mapper.lockInstallation(access.appId(), access.operationTenantId(), id) == null) throw new IllegalStateException("METADATA_APPLICATION_INSTALLATION_NOT_FOUND");
    }

    @Override
    public void insertPreview(ReleaseAccess access, StoredPreview stored) {
        requireTransaction(); requireActor(access, stored.requestedBy());
        var value = stored.preview();
        mapper.insertPreview(access.appId(), value.id(), value.installationId(), access.operationTenantId(), value.operation().name(),
                value.revertsApplicationId(), access.actor().id(), value.expiresAt().minusSeconds(600), value.expiresAt(),
                value.digest(), stored.installationDigest(), write(stored));
    }

    @Override
    public Optional<StoredPreview> findPreview(ReleaseAccess access, Long id) {
        return Optional.ofNullable(mapper.preview(access.appId(),access.operationTenantId(),id)).map(value -> {
            requireCurrent(value.schemaVersion()); return read(value.snapshot(),StoredPreview.class);
        });
    }

    @Override
    public Optional<StoredReceipt> findByKey(ReleaseAccess access, String key) { return stored(mapper.byKey(access.appId(),access.operationTenantId(), key)); }

    @Override
    public Optional<StoredReceipt> findReceipt(ReleaseAccess access, Long id) { return stored(mapper.receipt(access.appId(),access.operationTenantId(), id)); }

    @Override
    public boolean hasLaterApplication(ReleaseAccess access, Long id) { return mapper.hasLaterApplication(access.appId(),access.operationTenantId(), id); }

    @Override
    public boolean hasRevert(ReleaseAccess access, Long id) { return mapper.hasRevert(access.appId(),access.operationTenantId(), id); }

    @Override
    public void insertReceipt(ReleaseAccess access, StoredReceipt stored) {
        requireTransaction(); requireActor(access, stored.actorId());
        var value = stored.receipt();
        mapper.insertReceipt(access.appId(), value.id(), value.installationId(), stored.previewId(), access.operationTenantId(), value.operation().name(),
                value.revertsApplicationId(), value.requestDigest(), stored.idempotencyKey(), stored.reason(),
                access.actor().id(), value.appliedAt(), write(value));
        for (int i = 0; i < value.items().size(); i++) {
            var item = value.items().get(i);
            var plan = item.plan();
            mapper.insertItem(access.appId(), value.id(), i, plan.key().resourceType(), plan.key().resourceCode(),
                    item.nativeVersion().resourceId(), plan.installedVersionId(), item.nativeVersion().versionId(), plan.action().name(),
                    plan.key().owner().scope().name(), plan.key().owner().appId(), plan.key().owner().tenantId(),
                    write(plan.source()), write(item.before()), write(item.after()), write(item.nativeVersion().revision()), item.nativeVersion().contentDigest(),
                    item.nativeVersion().dependenciesDigest(), item.nativeVersion().bindingDigest(), write(item));
        }
    }

    @Override
    public List<HistoryEntry> history(ReleaseAccess access, Long installationId, long offset, int limit, String key) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("METADATA_APPLICATION_PAGE_INVALID");
        return mapper.history(access.appId(),access.operationTenantId(),installationId,offset,limit,key).stream().map(this::historyEntry).toList();
    }

    @Override
    public long count(ReleaseAccess access, Long installationId, String key) { return mapper.count(access.appId(),access.operationTenantId(),installationId,key); }

    private Optional<StoredReceipt> stored(MetadataApplicationMapper.ReceiptRow row) {
        return Optional.ofNullable(row).map(value -> {
            requireCurrent(value.schemaVersion());
            return new StoredReceipt(read(value.result(),Receipt.class),value.idempotencyKey(),value.actorId(),value.previewId(),value.reason());
        });
    }
    private HistoryEntry historyEntry(MetadataApplicationMapper.ReceiptRow row) {
        requireCurrent(row.schemaVersion());
        return HistoryEntry.current(read(row.result(),Receipt.class));
    }
    private static void requireCurrent(int schema) {
        if (schema != 2) throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                "METADATA_APPLICATION_SCHEMA_UNSUPPORTED","METADATA_APPLICATION_SCHEMA_UNSUPPORTED");
    }
    private String write(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JacksonException exception) { throw new IllegalStateException("METADATA_APPLICATION_SNAPSHOT_INVALID", exception); }
    }
    private <T> T read(String value, Class<T> type) {
        try { return json.readValue(value, type); }
        catch (JacksonException exception) { throw new IllegalStateException("METADATA_APPLICATION_SNAPSHOT_INVALID", exception); }
    }
    private static void requireActor(ReleaseAccess access, Long actorId) {
        if (access.actor().type() != PrincipalType.SYS_USER || !Objects.equals(access.actor().id(), actorId))
            throw new IllegalStateException("METADATA_APPLICATION_ACTOR_MISMATCH");
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("METADATA_APPLICATION_TRANSACTION_REQUIRED");
    }
}
