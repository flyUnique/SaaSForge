package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.EncryptedSecret;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public final class MybatisDataSourceConfigurationRevisionRepository
        implements DataSourceConfigurationRevisionRepository {

    private final DataSourceConfigurationRevisionMapper mapper;
    private final boolean includeLegacyMaterial;

    public MybatisDataSourceConfigurationRevisionRepository(DataSourceConfigurationRevisionMapper mapper) {
        this(mapper, false);
    }

    MybatisDataSourceConfigurationRevisionRepository(DataSourceConfigurationRevisionMapper mapper,
            boolean includeLegacyMaterial) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.includeLegacyMaterial = includeLegacyMaterial;
    }

    @Override
    public Optional<DataSourceConfigurationRevision> findLatestOwned(io.saasforge.metadata.installation.NativeMetadataOwner owner, Long versionId) {
        Objects.requireNonNull(owner); requirePositive(versionId, "versionId");
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        Long selected = mapper.selectLatestOwnedRevisionId(owner, versionId);
        return selected == null ? Optional.empty() : find(owner.appId(), selected);
    }

    @Override
    public void save(DataSourceConfigurationRevision revision) {
        Objects.requireNonNull(revision, "revision must not be null");
        if (mapper.insert(
                revision.id(),
                revision.appId(),
                revision.dataSourceId(),
                revision.dataSourceVersionId(),
                revision.dataSourceVersionDigest(),
                revision.metadataScope().name(),
                revision.tenantId(),
                revision.currentReference(),
                revision.connectionSnapshotJson(),
                revision.configurationIdentityDigest(),
                revision.secret() == null ? null : revision.secret().ciphertext(),
                revision.secret() == null ? null : revision.secret().iv(),
                revision.secret() == null ? null : revision.secret().keyVersion(),
                revision.createdBy(),
                revision.createdAt(),
                revision.revokedAt(),
                revision.legacyImportReference()
        ) != 1) {
            throw new IllegalStateException("DATA_SOURCE_CONFIG_REVISION_NOT_SAVED");
        }
    }

    @Override
    public Optional<DataSourceConfigurationRevision> find(Long appId, Long revisionId) {
        requirePositive(appId, "appId");
        requirePositive(revisionId, "revisionId");
        return Optional.ofNullable(mapper.select(appId, revisionId, includeLegacyMaterial)).map(this::toDomain);
    }

    @Override
    public Optional<DataSourceConfigurationRevision> lock(Long appId, Long operationTenantId, Long revisionId) {
        requirePositive(appId,"appId"); requirePositive(operationTenantId,"operationTenantId"); requirePositive(revisionId,"revisionId");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
        if (mapper.lockRevision(appId,operationTenantId,revisionId)==null) return Optional.empty();
        var revision=find(appId,revisionId).orElseThrow();
        if (revision.metadataScope()==MetadataScope.APP
                && mapper.lockGrant(appId,operationTenantId,revision.dataSourceId())==null) return Optional.empty();
        return Optional.of(revision);
    }

    @Override
    public Optional<DataSourceConfigurationRevision> lockOwned(
            io.saasforge.metadata.installation.NativeMetadataOwner owner, Long revisionId) {
        Objects.requireNonNull(owner, "owner");
        requirePositive(revisionId, "revisionId");
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
        if (mapper.lockOwnedRevision(owner, revisionId) == null) return Optional.empty();
        return find(owner.appId(), revisionId);
    }

    @Override
    public boolean revoke(Long appId, Long revisionId, Instant revokedAt) {
        requirePositive(appId, "appId");
        requirePositive(revisionId, "revisionId");
        Objects.requireNonNull(revokedAt, "revokedAt must not be null");
        return mapper.revoke(appId, revisionId, revokedAt) == 1;
    }

    private DataSourceConfigurationRevision toDomain(DataSourceConfigurationRevisionMapper.RevisionRow row) {
        return new DataSourceConfigurationRevision(
                row.id(), row.appId(), row.dataSourceId(), row.dataSourceVersionId(),
                row.dataSourceVersionDigest(), MetadataScope.valueOf(row.metadataScope()),
                row.tenantId(), row.currentReference(), row.connectionSnapshotJson(),
                row.configurationIdentityDigest(),
                row.secretCiphertext() == null ? null
                        : new EncryptedSecret(row.secretCiphertext(), row.secretIv(), row.secretKeyVersion()),
                row.createdBy(), row.createdAt(), row.revokedAt(), row.legacyImportReference()
        );
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }
}
