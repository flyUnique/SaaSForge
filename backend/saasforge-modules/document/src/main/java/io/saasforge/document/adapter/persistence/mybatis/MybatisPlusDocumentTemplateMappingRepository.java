package io.saasforge.document.adapter.persistence.mybatis;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateAudit;
import io.saasforge.security.PrincipalType;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.port.DocumentTemplateMappingRepository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.List;

public class MybatisPlusDocumentTemplateMappingRepository implements DocumentTemplateMappingRepository {

    private static final String ACTIVE_STATUS = "ACTIVE";

    private final DocumentTemplateMappingMapper mapper;
    private final ObjectMapper objectMapper;

    public MybatisPlusDocumentTemplateMappingRepository(
            DocumentTemplateMappingMapper mapper,
            ObjectMapper objectMapper
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null")
                .rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    @Override
    public Optional<DocumentTemplateMapping> findActive(Long appId, Long templateId, String mappingCode) {
        DocumentTemplateMappingEntity entity = mapper.selectOne(Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                .eq(DocumentTemplateMappingEntity::getAppId, appId)
                .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                .eq(DocumentTemplateMappingEntity::getMappingCode, mappingCode)
                .eq(DocumentTemplateMappingEntity::getStatus, ACTIVE_STATUS));
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public Optional<DocumentTemplateMapping> findActiveById(Long appId, Long templateId, Long mappingId) {
        DocumentTemplateMappingEntity entity = mapper.selectOne(
                Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                        .eq(DocumentTemplateMappingEntity::getAppId, appId)
                        .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                        .eq(DocumentTemplateMappingEntity::getId, mappingId)
                        .eq(DocumentTemplateMappingEntity::getStatus, ACTIVE_STATUS)
        );
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public List<DocumentTemplateMapping> findActiveByAppIdAndTemplateId(Long appId, Long templateId) {
        return mapper.selectList(Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                        .eq(DocumentTemplateMappingEntity::getAppId, appId)
                        .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                        .eq(DocumentTemplateMappingEntity::getStatus, ACTIVE_STATUS)
                        .orderByAsc(DocumentTemplateMappingEntity::getMappingCode))
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<DocumentTemplateMapping> findByAppIdAndTemplateId(Long appId, Long templateId) {
        if (appId == null || templateId == null) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                        .eq(DocumentTemplateMappingEntity::getAppId, appId)
                        .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                        .orderByAsc(DocumentTemplateMappingEntity::getMappingCode))
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<DocumentTemplateMapping> findById(Long appId, Long templateId, Long mappingId) {
        if (appId == null || templateId == null || mappingId == null) {
            return Optional.empty();
        }
        DocumentTemplateMappingEntity entity = mapper.selectOne(
                Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                        .eq(DocumentTemplateMappingEntity::getAppId, appId)
                        .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                        .eq(DocumentTemplateMappingEntity::getId, mappingId)
        );
        return Optional.ofNullable(entity).map(this::toDomain);
    }

    @Override
    public void save(DocumentTemplateMapping mapping) {
        Objects.requireNonNull(mapping, "mapping must not be null");
        DocumentTemplateMappingEntity entity = toEntity(mapping);
        if (mapping.versionNo() == 0) {
            mapping.audit().requireInitial(mapping.versionNo());
            if (mapper.insert(entity) != 1) throw new IllegalStateException("Document initial row was not inserted");
            return;
        }
        long expectedVersionNo = mapping.versionNo() - 1;
        if (expectedVersionNo < 0 || mapper.updateByAppIdAndVersion(entity, expectedVersionNo) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException(
                    "document template mapping was modified or deleted concurrently");
        }
    }

    @Override
    public boolean delete(Long appId, Long templateId, Long mappingId, long expectedVersionNo) {
        if (appId == null || templateId == null || mappingId == null) {
            return false;
        }
        return mapper.delete(Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                .eq(DocumentTemplateMappingEntity::getAppId, appId)
                .eq(DocumentTemplateMappingEntity::getTemplateId, templateId)
                .eq(DocumentTemplateMappingEntity::getId, mappingId)
                .eq(DocumentTemplateMappingEntity::getVersionNo, expectedVersionNo)) == 1;
    }

    @Override
    public void deleteByTemplate(Long appId, Long templateId) {
        if (appId == null || templateId == null) {
            return;
        }
        mapper.delete(Wrappers.lambdaQuery(DocumentTemplateMappingEntity.class)
                .eq(DocumentTemplateMappingEntity::getAppId, appId)
                .eq(DocumentTemplateMappingEntity::getTemplateId, templateId));
    }

    private DocumentTemplateMapping toDomain(DocumentTemplateMappingEntity entity) {
        try {
            DocumentTemplateMappingDefinition definition = objectMapper.readValue(
                    entity.getMappingDefinition(),
                    DocumentTemplateMappingDefinition.class
            );
            return new DocumentTemplateMapping(
                    entity.getId(),
                    entity.getAppId(),
                    entity.getTemplateId(),
                    entity.getMappingCode(),
                    entity.getMappingName(),
                    DocumentTemplateMappingStatus.valueOf(entity.getStatus()),
                    definition,
                    entity.getVersionNo(),
                new DocumentTemplateAudit(
                        new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getCreatedByType()), entity.getCreatedById(), entity.getCreatedExecutionReference()), entity.getCreatedAt(),
                        new MetadataMaintenanceActor(PrincipalType.valueOf(entity.getUpdatedByType()), entity.getUpdatedById(), entity.getUpdatedExecutionReference()), entity.getUpdatedAt())
            );
        } catch (JacksonException ex) {
            throw new IllegalStateException(
                    "failed to parse database document template mapping: templateId=%s, mappingCode=%s".formatted(
                            entity.getTemplateId(),
                            entity.getMappingCode()
                    ),
                    ex
            );
        }
    }

    private DocumentTemplateMappingEntity toEntity(DocumentTemplateMapping mapping) {
        try {
            String definition = objectMapper.writeValueAsString(mapping.definition());
            DocumentTemplateMappingEntity entity = new DocumentTemplateMappingEntity();
            entity.setId(mapping.id());
            entity.setAppId(mapping.appId());
            entity.setTemplateId(mapping.templateId());
            entity.setMappingCode(mapping.mappingCode());
            entity.setMappingName(mapping.mappingName());
            entity.setStatus(mapping.status().name());
            entity.setMappingDefinition(definition);
            entity.setDefinitionChecksum(sha256(definition));
            entity.setCreatedAt(mapping.createdAt());
            entity.setUpdatedAt(mapping.updatedAt());
            entity.setCreatedByType(mapping.audit().createdBy().type().name());
            entity.setCreatedById(mapping.audit().createdBy().id());
            entity.setCreatedExecutionReference(mapping.audit().createdBy().executionReference());
            entity.setUpdatedByType(mapping.audit().updatedBy().type().name());
            entity.setUpdatedById(mapping.audit().updatedBy().id());
            entity.setUpdatedExecutionReference(mapping.audit().updatedBy().executionReference());
            entity.setVersionNo(mapping.versionNo());
            return entity;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("failed to serialize document template mapping", exception);
        }
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
