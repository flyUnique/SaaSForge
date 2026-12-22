package io.saasforge.contract.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningAuthorizationStatus;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractTemplateRepository.ContractTemplateChange;
import io.saasforge.esign.domain.EsignSignMode;

import java.util.List;
import java.util.Map;

public final class ContractEntityConverter {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<ContractSignerDefinition>> SIGNER_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<ContractSignFieldDefinition>> FIELD_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<String>> ERROR_TYPE = new TypeReference<>() { };

    private ContractEntityConverter() {
    }

    public static ContractSigningEntityEntity toEntity(ContractSigningEntity source) {
        ContractSigningEntityEntity target = new ContractSigningEntityEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setEntityCode(source.entityCode());
        target.setEntityName(source.entityName());
        target.setRegistrationNo(source.registrationNo());
        target.setJurisdiction(source.jurisdiction());
        target.setRegisteredAddress(source.registeredAddress());
        target.setStatus(source.status().name());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractSigningEntity toDomain(ContractSigningEntityEntity source) {
        return new ContractSigningEntity(
                source.getId(),
                source.getAppId(),
                source.getEntityCode(),
                source.getEntityName(),
                source.getRegistrationNo(),
                source.getJurisdiction(),
                source.getRegisteredAddress(),
                ContractSigningIdentityStatus.valueOf(source.getStatus()),
                source.getCreatedAt(),
                source.getUpdatedAt(),
                source.getVersionNo()
        );
    }

    public static ContractSignerProfileEntity toEntity(ContractSignerProfile source) {
        ContractSignerProfileEntity target = new ContractSignerProfileEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setSignerCode(source.signerCode());
        target.setSignerName(source.signerName());
        target.setMobile(source.mobile());
        target.setEmail(source.email());
        target.setStatus(source.status().name());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractSignerProfile toDomain(ContractSignerProfileEntity source) {
        return new ContractSignerProfile(
                source.getId(),
                source.getAppId(),
                source.getSignerCode(),
                source.getSignerName(),
                source.getMobile(),
                source.getEmail(),
                ContractSigningIdentityStatus.valueOf(source.getStatus()),
                source.getCreatedAt(),
                source.getUpdatedAt(),
                source.getVersionNo()
        );
    }

    public static ContractSigningAuthorizationEntity toEntity(ContractSigningAuthorization source) {
        ContractSigningAuthorizationEntity target = new ContractSigningAuthorizationEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setSigningEntityId(source.signingEntityId());
        target.setSignerProfileId(source.signerProfileId());
        target.setCapacity(source.capacity().name());
        target.setAuthorizationStatus(source.authorizationStatus().name());
        target.setEffectiveFrom(source.effectiveFrom());
        target.setEffectiveTo(source.effectiveTo());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractSigningAuthorization toDomain(ContractSigningAuthorizationEntity source) {
        return new ContractSigningAuthorization(
                source.getId(),
                source.getAppId(),
                source.getSigningEntityId(),
                source.getSignerProfileId(),
                ContractSigningCapacity.valueOf(source.getCapacity()),
                ContractSigningAuthorizationStatus.valueOf(source.getAuthorizationStatus()),
                source.getEffectiveFrom(),
                source.getEffectiveTo(),
                source.getCreatedAt(),
                source.getUpdatedAt(),
                source.getVersionNo()
        );
    }

    public static ContractSealProfileEntity toEntity(ContractSealProfile source) {
        ContractSealProfileEntity target = new ContractSealProfileEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setSigningEntityId(source.signingEntityId());
        target.setSealCode(source.sealCode());
        target.setSealName(source.sealName());
        target.setPurpose(source.purpose());
        target.setStatus(source.status().name());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractSealProfile toDomain(ContractSealProfileEntity source) {
        return new ContractSealProfile(
                source.getId(),
                source.getAppId(),
                source.getSigningEntityId(),
                source.getSealCode(),
                source.getSealName(),
                source.getPurpose(),
                ContractSigningIdentityStatus.valueOf(source.getStatus()),
                source.getCreatedAt(),
                source.getUpdatedAt(),
                source.getVersionNo()
        );
    }

    public static ContractTemplateEntity toEntity(ContractTemplate source) {
        ContractTemplateEntity target = new ContractTemplateEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setTemplateCode(source.templateCode());
        target.setTemplateName(source.templateName());
        target.setBizScene(source.bizScene());
        target.setStatus(source.status().name());
        target.setCurrentPublishedVersionId(source.currentPublishedVersionId());
        target.setDescription(source.description());
        target.setCreatedBy(source.createdBy());
        target.setUpdatedBy(source.updatedBy());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractTemplate toDomain(ContractTemplateEntity source) {
        return new ContractTemplate(
                source.getId(), source.getAppId(), source.getTemplateCode(), source.getTemplateName(),
                source.getBizScene(), ContractTemplateStatus.valueOf(source.getStatus()),
                source.getCurrentPublishedVersionId(), source.getDescription(), source.getCreatedBy(),
                source.getUpdatedBy(), source.getCreatedAt(), source.getUpdatedAt(), source.getVersionNo()
        );
    }

    public static ContractTemplateVersionEntity toEntity(ContractTemplateVersion source, ObjectMapper objectMapper) {
        ContractTemplateVersionEntity target = new ContractTemplateVersionEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setTemplateId(source.templateId());
        target.setVersionNo(source.versionNo());
        target.setVersionName(source.versionName());
        target.setStatus(source.status().name());
        target.setDocumentTemplateId(source.documentTemplateId());
        target.setDocumentRevisionId(source.documentRevisionId());
        target.setDocumentMappingId(source.documentMappingId());
        target.setVariableSchema(writeJson(objectMapper, source.variableSchema()));
        target.setSignerSchema(writeJson(objectMapper, source.signerSchema()));
        target.setSignFieldSchema(writeJson(objectMapper, source.signFieldSchema()));
        target.setSampleData(writeJson(objectMapper, source.sampleData()));
        target.setValidationStatus(source.validationStatus());
        target.setValidationErrors(writeJson(objectMapper, source.validationErrors()));
        target.setChangeSummary(source.changeSummary());
        target.setCreatedBy(source.createdBy());
        target.setUpdatedBy(source.updatedBy());
        target.setSubmittedBy(source.submittedBy());
        target.setPublishedBy(source.publishedBy());
        target.setRetiredBy(source.retiredBy());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setSubmittedAt(source.submittedAt());
        target.setPublishedAt(source.publishedAt());
        target.setRetiredAt(source.retiredAt());
        target.setRowVersionNo(source.rowVersionNo());
        target.setPreviewInputHash(source.previewInputHash());
        target.setPreviewPdfChecksum(source.previewPdfChecksum());
        target.setPreviewPageCount(source.previewPageCount());
        target.setPreviewedAt(source.previewedAt());
        return target;
    }

    public static ContractTemplateVersion toDomain(
            ContractTemplateVersionEntity source,
            ContractTemplatePolicyEntity policy,
            List<ContractTemplateOptionEntity> entityOptions,
            List<ContractTemplateOptionEntity> signerOptions,
            List<ContractTemplateOptionEntity> sealOptions,
            ObjectMapper objectMapper
    ) {
        return new ContractTemplateVersion(
                source.getId(), source.getAppId(), source.getTemplateId(), source.getVersionNo(),
                source.getVersionName(), ContractTemplateVersionStatus.valueOf(source.getStatus()),
                source.getDocumentTemplateId(), source.getDocumentRevisionId(), source.getDocumentMappingId(),
                readJson(objectMapper, source.getVariableSchema(), MAP_TYPE),
                readJson(objectMapper, source.getSignerSchema(), SIGNER_TYPE),
                readJson(objectMapper, source.getSignFieldSchema(), FIELD_TYPE),
                readJson(objectMapper, source.getSampleData(), MAP_TYPE),
                source.getValidationStatus(), readJson(objectMapper, source.getValidationErrors(), ERROR_TYPE),
                source.getChangeSummary(), source.getCreatedBy(), source.getUpdatedBy(), source.getSubmittedBy(),
                source.getPublishedBy(), source.getRetiredBy(), source.getCreatedAt(), source.getUpdatedAt(),
                source.getSubmittedAt(), source.getPublishedAt(), source.getRetiredAt(), source.getRowVersionNo(),
                source.getPreviewInputHash(), source.getPreviewPdfChecksum(), source.getPreviewPageCount(),
                source.getPreviewedAt(),
                toDomain(policy),
                new SigningOptions(
                        entityOptions.stream().map(option -> new ContractTemplateEntityOption(
                                option.getId(), option.getReferenceId(), option.getDefaultOption()
                        )).toList(),
                        signerOptions.stream().map(option -> new ContractTemplateSignerOption(
                                option.getId(), option.getReferenceId(), option.getDefaultOption()
                        )).toList(),
                        sealOptions.stream().map(option -> new ContractTemplateSealOption(
                                option.getId(), option.getReferenceId(), option.getDefaultOption()
                        )).toList()
                )
        );
    }

    public static ContractTemplatePolicyEntity toEntity(ContractTemplateSigningPolicy source) {
        if (source == null) {
            return null;
        }
        ContractTemplatePolicyEntity target = new ContractTemplatePolicyEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setTemplateVersionId(source.templateVersionId());
        target.setSignMode(source.signMode().name());
        target.setSignDeadlineDays(source.signDeadlineDays());
        target.setAllowRuntimeSelection(source.allowRuntimeSelection());
        target.setCreatedAt(source.createdAt());
        target.setUpdatedAt(source.updatedAt());
        target.setVersionNo(source.versionNo());
        return target;
    }

    public static ContractTemplateOptionEntity toEntity(
            Long id,
            Long appId,
            Long versionId,
            Long referenceId,
            boolean defaultOption,
            java.time.Instant now
    ) {
        ContractTemplateOptionEntity target = new ContractTemplateOptionEntity();
        target.setId(id);
        target.setAppId(appId);
        target.setTemplateVersionId(versionId);
        target.setReferenceId(referenceId);
        target.setDefaultOption(defaultOption);
        target.setCreatedAt(now);
        target.setUpdatedAt(now);
        target.setVersionNo(0L);
        return target;
    }

    public static ContractTemplateChangeEntity toEntity(
            ContractTemplateChange source,
            ObjectMapper objectMapper
    ) {
        ContractTemplateChangeEntity target = new ContractTemplateChangeEntity();
        target.setId(source.id());
        target.setAppId(source.appId());
        target.setTemplateId(source.templateId());
        target.setVersionId(source.versionId());
        target.setAction(source.action());
        target.setOperatorId(source.operatorId());
        target.setSnapshot(writeJson(objectMapper, source.snapshot()));
        target.setReason(source.reason());
        target.setCreatedAt(source.createdAt());
        return target;
    }

    private static ContractTemplateSigningPolicy toDomain(ContractTemplatePolicyEntity source) {
        if (source == null) {
            return null;
        }
        return new ContractTemplateSigningPolicy(
                source.getId(), source.getAppId(), source.getTemplateVersionId(),
                EsignSignMode.valueOf(source.getSignMode()), source.getSignDeadlineDays(),
                source.getAllowRuntimeSelection(), source.getCreatedAt(), source.getUpdatedAt(), source.getVersionNo()
        );
    }

    private static String writeJson(ObjectMapper objectMapper, Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to serialize contract template data", ex);
        }
    }

    private static <T> T readJson(ObjectMapper objectMapper, String value, TypeReference<T> type) {
        try {
            return objectMapper.readerFor(type).with(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to parse contract template data", ex);
        }
    }

}
