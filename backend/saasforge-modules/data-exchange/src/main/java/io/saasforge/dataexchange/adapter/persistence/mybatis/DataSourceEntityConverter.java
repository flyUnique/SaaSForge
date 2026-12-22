package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;

public final class DataSourceEntityConverter {

    public DataSourceEntity toEntity(Long appId, ExchangeDataSource source) {
        if (!java.util.Objects.equals(appId, source.appId())) {
            throw new IllegalArgumentException("Exchange owner App does not match repository App");
        }
        DataSourceEntity entity = new DataSourceEntity();
        ExchangeEntityMappingSupport.populateScopedResource(
                entity,
                appId,
                source.dataSourceId(),
                source.scope().name(),
                source.tenantId(),
                source.currentPublishedVersionId(),
                source.enabled(),
                source.createdAt(),
                source.updatedAt()
        );
        entity.setDataSourceCode(source.dataSourceCode());
        entity.setStateVersion(source.stateVersion());
        return entity;
    }

    public ExchangeDataSource toDomain(DataSourceEntity entity) {
        return new ExchangeDataSource(
                entity.getId(),
                entity.getAppId(),
                entity.getDataSourceCode(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getTenantId(),
                entity.getCurrentPublishedVersionId(),
                entity.isEnabled(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getStateVersion()
        );
    }

    public DataSourceVersionEntity toEntity(ExchangeDataSourceVersion source) {
        DataSourceVersionEntity entity = new DataSourceVersionEntity();
        ExchangeEntityMappingSupport.populateVersion(
                entity,
                source.versionId(),
                source.versionNo(),
                source.source().name(),
                source.contentDigest(),
                source.status().name(),
                source.audit(),
                source.createdAt()
        );
        entity.setDataSourceId(source.dataSourceId());
        entity.setDatabaseType(source.databaseType());
        entity.setCredentialMode(source.credentialMode().name());
        entity.setConfigRef(source.configRef());
        if (source.credentialEnvelope() != null) {
            entity.setSecretCiphertext(source.credentialEnvelope().ciphertext());
            entity.setSecretIv(source.credentialEnvelope().iv());
            entity.setSecretKeyVersion(source.credentialEnvelope().keyVersion());
        }
        entity.setConnectionConfigJson(source.connectionConfigJson());
        entity.setResourcePolicyJson(source.resourcePolicyJson());
        entity.setTenantIsolationMode(source.tenantIsolationMode().name());
        entity.setArchiveReason(source.archiveReason() == null ? null : source.archiveReason().name());
        entity.setPinnedExecutionAllowed(source.pinnedExecutionAllowed());
        return entity;
    }

    public ExchangeDataSourceVersion toDomain(DataSourceVersionEntity entity) {
        return new ExchangeDataSourceVersion(
                entity.getId(),
                entity.getDataSourceId(),
                entity.getVersionNo(),
                ExchangeConfigSource.valueOf(entity.getSource()),
                entity.getDatabaseType(),
                CredentialMode.valueOf(entity.getCredentialMode()),
                entity.getConfigRef(),
                toCredentialEnvelope(entity),
                entity.getConnectionConfigJson(),
                entity.getResourcePolicyJson(),
                TenantIsolationMode.valueOf(entity.getTenantIsolationMode()),
                entity.getContentDigest(),
                ExchangeVersionStatus.valueOf(entity.getStatus()),
                ExchangeEntityMappingSupport.toAudit(entity),
                entity.getCreatedAt(),
                entity.getArchiveReason() == null ? null : ExchangeArchiveReason.valueOf(entity.getArchiveReason()),
                entity.isPinnedExecutionAllowed(),
                CredentialMode.ENCRYPTED_DB.name().equals(entity.getCredentialMode())
                        && entity.getSecretCiphertext() == null
        );
    }

    private EncryptedCredentialEnvelope toCredentialEnvelope(DataSourceVersionEntity entity) {
        if (entity.getSecretCiphertext() == null
                && entity.getSecretIv() == null
                && entity.getSecretKeyVersion() == null) {
            return null;
        }
        return new EncryptedCredentialEnvelope(
                entity.getSecretCiphertext(),
                entity.getSecretIv(),
                entity.getSecretKeyVersion()
        );
    }

    public DataSourceTenantGrantEntity toEntity(ExchangeDataSourceTenantGrant source) {
        DataSourceTenantGrantEntity entity = new DataSourceTenantGrantEntity();
        entity.setId(source.grantId());
        entity.setDataSourceId(source.dataSourceId());
        entity.setTenantId(source.tenantId());
        entity.setGrantedBy(source.grantedBy());
        entity.setCreatedAt(source.createdAt());
        entity.setGrantVersion(source.grantVersion());
        return entity;
    }

    public ExchangeDataSourceTenantGrant toDomain(DataSourceTenantGrantEntity entity) {
        return new ExchangeDataSourceTenantGrant(
                entity.getId(),
                entity.getDataSourceId(),
                entity.getTenantId(),
                entity.getGrantedBy(),
                entity.getCreatedAt(),
                entity.getGrantVersion()
        );
    }
}
