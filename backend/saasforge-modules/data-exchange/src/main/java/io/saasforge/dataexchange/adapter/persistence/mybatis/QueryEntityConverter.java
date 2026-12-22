package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;

public final class QueryEntityConverter {

    public QueryEntity toEntity(Long appId, ExchangeQuery source) {
        if (!java.util.Objects.equals(appId, source.appId())) {
            throw new IllegalArgumentException("Exchange owner App does not match repository App");
        }
        QueryEntity entity = new QueryEntity();
        ExchangeEntityMappingSupport.populateScopedResource(
                entity,
                appId,
                source.queryId(),
                source.scope().name(),
                source.tenantId(),
                source.currentPublishedVersionId(),
                source.enabled(),
                source.createdAt(),
                source.updatedAt()
        );
        entity.setQueryCode(source.queryCode());
        entity.setStateVersion(source.stateVersion());
        return entity;
    }

    public ExchangeQuery toDomain(QueryEntity entity) {
        return new ExchangeQuery(
                entity.getId(),
                entity.getAppId(),
                entity.getQueryCode(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getTenantId(),
                entity.getCurrentPublishedVersionId(),
                entity.isEnabled(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getStateVersion()
        );
    }

    public QueryVersionEntity toEntity(ExchangeQueryVersion source) {
        QueryVersionEntity entity = new QueryVersionEntity();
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
        entity.setQueryId(source.queryId());
        entity.setSql(source.sql());
        entity.setDataScope(source.dataScope().name());
        entity.setDataSourceId(source.dataSourceId());
        entity.setDataSourceVersionId(source.dataSourceVersionId());
        entity.setDataSourceVersionDigest(source.dataSourceVersionDigest());
        entity.setSecurityScopeContractJson(source.securityScopeContract() == null
                ? null
                : source.securityScopeContract().canonicalJson());
        entity.setSecurityScopeContractDigest(source.securityScopeContractDigest());
        entity.setParameterSchemaJson(source.parameterSchemaJson());
        entity.setOutputSchemaJson(source.outputSchemaJson());
        entity.setMaxRows(source.maxRows());
        entity.setQueryTimeoutSeconds(source.queryTimeoutSeconds());
        entity.setArchiveReason(source.archiveReason() == null ? null : source.archiveReason().name());
        entity.setPinnedExecutionAllowed(source.pinnedExecutionAllowed());
        return entity;
    }

    public ExchangeQueryVersion toDomain(QueryVersionEntity entity) {
        return new ExchangeQueryVersion(
                entity.getId(),
                entity.getQueryId(),
                entity.getVersionNo(),
                ExchangeConfigSource.valueOf(entity.getSource()),
                entity.getSql(),
                QueryDataScope.valueOf(entity.getDataScope()),
                entity.getDataSourceId(),
                entity.getDataSourceVersionId(),
                entity.getDataSourceVersionDigest(),
                entity.getParameterSchemaJson(),
                entity.getOutputSchemaJson(),
                entity.getMaxRows(),
                entity.getQueryTimeoutSeconds(),
                entity.getContentDigest(),
                ExchangeVersionStatus.valueOf(entity.getStatus()),
                ExchangeEntityMappingSupport.toAudit(entity),
                entity.getCreatedAt(),
                entity.getArchiveReason() == null ? null : ExchangeArchiveReason.valueOf(entity.getArchiveReason()),
                entity.isPinnedExecutionAllowed(),
                entity.getSecurityScopeContractJson() == null
                        ? null
                        : QuerySecurityScopeContract.fromCanonicalJson(entity.getSecurityScopeContractJson()),
                entity.getSecurityScopeContractDigest()
        );
    }
}
