package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;

public final class TemplateEntityConverter {

    public TemplateEntity toEntity(Long appId, ExchangeTemplate source) {
        if (!java.util.Objects.equals(appId, source.appId())) {
            throw new IllegalArgumentException("Exchange owner App does not match repository App");
        }
        TemplateEntity entity = new TemplateEntity();
        ExchangeEntityMappingSupport.populateScopedResource(
                entity,
                appId,
                source.templateId(),
                source.scope().name(),
                source.tenantId(),
                source.currentPublishedVersionId(),
                source.enabled(),
                source.createdAt(),
                source.updatedAt()
        );
        entity.setTemplateCode(source.templateCode());
        entity.setDirection(source.direction().name());
        return entity;
    }

    public ExchangeTemplate toDomain(TemplateEntity entity) {
        return new ExchangeTemplate(
                entity.getId(),
                entity.getAppId(),
                entity.getTemplateCode(),
                ExchangeDirection.valueOf(entity.getDirection()),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getTenantId(),
                entity.getCurrentPublishedVersionId(),
                entity.isEnabled(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }

    public TemplateVersionEntity toEntity(ExchangeTemplateVersion source) {
        TemplateVersionEntity entity = new TemplateVersionEntity();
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
        entity.setTemplateId(source.templateId());
        entity.setProcessingMode(source.processingMode().name());
        entity.setTemplateFileCode(source.templateFileCode());
        entity.setQueryVersionId(source.queryVersionId());
        entity.setImportHandlerCode(source.importHandlerCode());
        entity.setImportCommitMode(enumName(source.importCommitMode()));
        entity.setImportExecutionMode(enumName(source.importExecutionMode()));
        entity.setDefinitionJson(source.definitionJson());
        entity.setMaxRows(source.maxRows());
        entity.setTimeoutSeconds(source.timeoutSeconds());
        return entity;
    }

    public ExchangeTemplateVersion toDomain(TemplateVersionEntity entity) {
        return new ExchangeTemplateVersion(
                entity.getId(),
                entity.getTemplateId(),
                entity.getVersionNo(),
                ExchangeConfigSource.valueOf(entity.getSource()),
                ExchangeProcessingMode.valueOf(entity.getProcessingMode()),
                entity.getTemplateFileCode(),
                entity.getQueryVersionId(),
                entity.getImportHandlerCode(),
                enumValue(ImportCommitMode.class, entity.getImportCommitMode()),
                enumValue(ImportExecutionMode.class, entity.getImportExecutionMode()),
                entity.getDefinitionJson(),
                entity.getMaxRows(),
                entity.getTimeoutSeconds(),
                entity.getContentDigest(),
                ExchangeVersionStatus.valueOf(entity.getStatus()),
                ExchangeEntityMappingSupport.toAudit(entity),
                entity.getCreatedAt()
        );
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return value == null ? null : Enum.valueOf(type, value);
    }
}
