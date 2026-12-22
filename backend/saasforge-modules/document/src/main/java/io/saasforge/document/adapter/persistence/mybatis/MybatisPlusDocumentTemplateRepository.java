package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateAudit;
import io.saasforge.security.PrincipalType;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRepository;

import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusDocumentTemplateRepository implements DocumentTemplateRepository {

    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final TypeReference<Map<String, Object>> CONFIG_PAYLOAD_TYPE = new TypeReference<>() {
    };

    private final DocumentTemplateMapper mapper;
    private final ObjectMapper objectMapper;

    public MybatisPlusDocumentTemplateRepository(DocumentTemplateMapper mapper, ObjectMapper objectMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public Optional<DocumentTemplate> findActive(Long appId, String templateCode, String templateVersion) {
        DocumentTemplateEntity entity = mapper.selectOne(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                .eq(DocumentTemplateEntity::getTemplateCode, templateCode)
                .eq(DocumentTemplateEntity::getTemplateVersion, templateVersion)
                .eq(DocumentTemplateEntity::getStatus, ACTIVE_STATUS));
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public Optional<DocumentTemplate> findActiveById(Long appId, Long templateId) {
        DocumentTemplateEntity entity = mapper.selectOne(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                .eq(DocumentTemplateEntity::getId, templateId)
                .eq(DocumentTemplateEntity::getStatus, ACTIVE_STATUS));
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public List<DocumentTemplate> findActiveByAppId(Long appId) {
        return mapper.selectList(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                        .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                        .eq(DocumentTemplateEntity::getStatus, ACTIVE_STATUS)
                        .orderByAsc(DocumentTemplateEntity::getTemplateCode)
                        .orderByAsc(DocumentTemplateEntity::getTemplateVersion))
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<DocumentTemplate> findById(Long appId, Long templateId) {
        if (appId == null || templateId == null) {
            return Optional.empty();
        }
        DocumentTemplateEntity entity = mapper.selectOne(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                .eq(DocumentTemplateEntity::getId, templateId));
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public List<DocumentTemplate> findByAppId(Long appId) {
        if (appId == null) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                        .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                        .orderByAsc(DocumentTemplateEntity::getTemplateCode)
                        .orderByAsc(DocumentTemplateEntity::getTemplateVersion))
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public void save(DocumentTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        DocumentTemplateEntity entity = toEntity(template);
        if (template.versionNo() == 0) {
            template.audit().requireInitial(template.versionNo());
            if (mapper.insert(entity) != 1) throw new IllegalStateException("Document initial row was not inserted");
            return;
        }
        long expectedVersionNo = template.versionNo() - 1;
        if (expectedVersionNo < 0 || mapper.updateByAppIdAndVersion(entity, expectedVersionNo) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException(
                    "document template was modified or deleted concurrently");
        }
    }

    @Override
    public boolean delete(Long appId, Long templateId, long expectedVersionNo) {
        if (appId == null || templateId == null) {
            return false;
        }
        return mapper.delete(Wrappers.lambdaQuery(DocumentTemplateEntity.class)
                .eq(DocumentTemplateEntity::getAppId, appId)
                .and(query -> query.eq(DocumentTemplateEntity::getInstallationOnly, false).or().isNotNull(DocumentTemplateEntity::getPublishedRevisionId))
                .eq(DocumentTemplateEntity::getId, templateId)
                .eq(DocumentTemplateEntity::getVersionNo, expectedVersionNo)) == 1;
    }

    private DocumentTemplate toDomain(DocumentTemplateEntity entity) {
        return new DocumentTemplate(
                entity.getId(),
                entity.getAppId(),
                entity.getTemplateCode(),
                entity.getTemplateVersion(),
                entity.getTemplateName(),
                DocumentTemplateType.valueOf(entity.getTemplateType()),
                source(entity),
                entity.getContentType(),
                entity.getChecksumSha256(),
                DocumentTemplateStatus.valueOf(entity.getStatus()),
                readConfigPayload(entity),
                entity.getVersionNo(),
                new DocumentTemplateAudit(
                        new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getCreatedByType()), entity.getCreatedById(), entity.getCreatedExecutionReference()), entity.getCreatedAt(),
                        new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getUpdatedByType()), entity.getUpdatedById(), entity.getUpdatedExecutionReference()), entity.getUpdatedAt())
        );
    }

    private DocumentTemplateEntity toEntity(DocumentTemplate template) {
        try {
            DocumentTemplateEntity entity = new DocumentTemplateEntity();
            entity.setId(template.id());
            entity.setInstallationOnly(false);
            entity.setAppId(template.appId());
            entity.setTemplateCode(template.templateCode());
            entity.setTemplateVersion(template.templateVersion());
            entity.setTemplateName(template.templateName());
            entity.setTemplateType(template.templateType().name());
            entity.setSourceType(template.source().type().name());
            entity.setFileTenantId(template.source().fileTenantId());
            entity.setFileCode(template.source().fileCode());
            entity.setLocalPath(template.source().localPath());
            entity.setContentType(template.contentType());
            entity.setChecksumSha256(template.checksumSha256());
            entity.setStatus(template.status().name());
            entity.setConfigPayload(objectMapper.writeValueAsString(template.configPayload()));
            entity.setCreatedAt(template.createdAt());
            entity.setUpdatedAt(template.updatedAt());
            entity.setCreatedByType(template.audit().createdBy().type().name());
            entity.setCreatedById(template.audit().createdBy().id());
            entity.setCreatedExecutionReference(template.audit().createdBy().executionReference());
            entity.setUpdatedByType(template.audit().updatedBy().type().name());
            entity.setUpdatedById(template.audit().updatedBy().id());
            entity.setUpdatedExecutionReference(template.audit().updatedBy().executionReference());
            entity.setVersionNo(template.versionNo());
            return entity;
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize document template config", ex);
        }
    }

    private DocumentTemplateSource source(DocumentTemplateEntity entity) {
        DocumentTemplateSourceType sourceType = DocumentTemplateSourceType.valueOf(entity.getSourceType());
        return switch (sourceType) {
            case FILE_ASSET -> DocumentTemplateSource.fileAsset(entity.getFileTenantId(), entity.getFileCode());
            case LOCAL_PATH -> DocumentTemplateSource.localPath(entity.getLocalPath());
        };
    }

    private Map<String, Object> readConfigPayload(DocumentTemplateEntity entity) {
        String payload = entity.getConfigPayload();
        if (payload == null || payload.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(payload, CONFIG_PAYLOAD_TYPE);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to parse document template config: id=" + entity.getId(), ex);
        }
    }
}
