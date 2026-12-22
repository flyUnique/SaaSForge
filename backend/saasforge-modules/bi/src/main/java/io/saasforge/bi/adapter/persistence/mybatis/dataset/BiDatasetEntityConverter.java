package io.saasforge.bi.adapter.persistence.mybatis.dataset;

import io.saasforge.bi.application.release.BiPortableContent;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiPersistenceJson;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiMaintenanceActorType;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.List;
import java.util.Objects;

public final class BiDatasetEntityConverter {

    private final BiPersistenceJson json;

    public String writeInstalledDatasetContent(BiPortableContent.Dataset value) {
        return json.write(value, "portableContent");
    }

    public BiPortableContent.Dataset readInstalledDatasetContent(String value) {
        return json.read(value, BiPortableContent.Dataset.class, "portableContent");
    }

    public BiDatasetEntityConverter(ObjectMapper objectMapper) {
        this.json = new BiPersistenceJson(objectMapper);
    }

    public BiDatasetEntity toEntity(BiDataset dataset) {
        Objects.requireNonNull(dataset, "dataset");
        BiDatasetEntity entity = new BiDatasetEntity();
        entity.setId(dataset.id());
        entity.setAppId(dataset.appId());
        entity.setDatasetCode(dataset.code());
        entity.setDatasetName(dataset.name());
        entity.setDescription(dataset.description());
        entity.setCurrentPublishedVersionId(dataset.currentPublishedVersionId());
        entity.setEnabled(dataset.enabled());
        entity.setCreatedBy(dataset.createdBy());
        entity.setUpdatedBy(dataset.updatedBy());
        entity.setCreatedAt(dataset.createdAt());
        entity.setUpdatedAt(dataset.updatedAt());
        entity.setVersionNo(dataset.versionNo());
        return entity;
    }

    public BiDataset toDomain(BiDatasetEntity entity) {
        Objects.requireNonNull(entity, "entity");
        return new BiDataset(
                entity.getId(), entity.getAppId(), entity.getDatasetCode(), entity.getDatasetName(),
                entity.getDescription(), entity.getCurrentPublishedVersionId(), entity.isEnabled(),
                entity.getCreatedBy(), entity.getUpdatedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getVersionNo());
    }

    public BiDatasetVersionEntity toEntity(BiDatasetVersion version) {
        Objects.requireNonNull(version, "version");
        BiDatasetVersionEntity entity = new BiDatasetVersionEntity();
        entity.setId(version.versionId());
        entity.setAppId(version.appId());
        entity.setDatasetId(version.datasetId());
        entity.setRevisionNo(version.revisionNo());
        entity.setStatus(version.status().name());
        entity.setContentDigest(version.contentDigest());
        writeValidation(entity, version.validation());
        writeAudit(entity, version.audit());
        entity.setVersionNo(version.versionNo());
        entity.setExchangeQueryId(version.exchangeQueryId());
        entity.setExchangeQueryVersionId(version.exchangeQueryVersionId());
        entity.setExchangeQueryDigest(version.exchangeQueryDigest());
        entity.setExchangeDataSourceId(version.exchangeDataSourceId());
        entity.setExchangeDataSourceVersionId(version.exchangeDataSourceVersionId());
        entity.setExchangeDataSourceDigest(version.exchangeDataSourceDigest());
        entity.setParameterSchemaSnapshot(version.parameterSchemaSnapshot());
        entity.setOutputSchemaSnapshot(version.outputSchemaSnapshot());
        entity.setParameterBindingPayload(json.write(
                version.parameterBindings().stream().map(this::toPayload).toList(),
                "parameterBindingPayload"));
        entity.setDataScopeResourceCode(version.dataScopeResourceCode());
        entity.setDataScopeEnforcement(version.dataScopeEnforcement().name());
        entity.setQuerySecurityScopeContractDigest(version.querySecurityScopeContractDigest());
        entity.setMaxRows(version.maxRows());
        entity.setQueryTimeoutSeconds(version.queryTimeoutSeconds());
        entity.setCacheTtlSeconds(version.cacheTtlSeconds());
        return entity;
    }

    public BiDatasetVersion toDomain(BiDatasetVersionEntity entity) {
        Objects.requireNonNull(entity, "entity");
        BiValidationResult validation = json.validation(
                entity.getValidationStatus(), entity.getValidatedDigest(),
                entity.getValidationSummaryPayload(), entity.getValidatedAt());
        List<BindingPayload> payloads = json.readList(
                entity.getParameterBindingPayload(), new TypeReference<>() { },
                "parameterBindingPayload");
        return new BiDatasetVersion(
                entity.getId(), entity.getAppId(), entity.getDatasetId(), entity.getRevisionNo(),
                json.enumeration(entity.getStatus(), BiVersionStatus.class, "status"),
                entity.getExchangeQueryId(), entity.getExchangeQueryVersionId(),
                entity.getExchangeQueryDigest(), entity.getExchangeDataSourceId(),
                entity.getExchangeDataSourceVersionId(), entity.getExchangeDataSourceDigest(),
                json.canonicalObject(
                        entity.getParameterSchemaSnapshot(), "parameterSchemaSnapshot"),
                json.canonicalArray(entity.getOutputSchemaSnapshot(), "outputSchemaSnapshot"),
                payloads.stream().map(this::toDomain).toList(), entity.getDataScopeResourceCode(),
                json.enumeration(entity.getDataScopeEnforcement(),
                        BiDataScopeEnforcement.class, "dataScopeEnforcement"),
                entity.getQuerySecurityScopeContractDigest(), entity.getMaxRows(),
                entity.getQueryTimeoutSeconds(), entity.getCacheTtlSeconds(),
                entity.getContentDigest(), validation, audit(entity), entity.getVersionNo());
    }

    private BindingPayload toPayload(DatasetParameterBinding binding) {
        return new BindingPayload(
                binding.parameterName(), binding.bindingType().name(),
                json.scalarPayload(binding.fixedValue()), binding.viewerFilterKey(),
                binding.required(), json.scalarPayload(binding.defaultValue()));
    }

    private DatasetParameterBinding toDomain(BindingPayload payload) {
        return new DatasetParameterBinding(
                payload.parameterName(),
                json.enumeration(payload.bindingType(), DatasetParameterBindingType.class,
                        "parameterBindingPayload.bindingType"),
                json.scalar(payload.fixedValue(), "parameterBindingPayload.fixedValue"),
                payload.viewerFilterKey(), payload.required(),
                json.scalar(payload.defaultValue(), "parameterBindingPayload.defaultValue"));
    }

    void writeValidation(BiDatasetVersionEntity entity, BiValidationResult validation) {
        entity.setValidationStatus(json.validationStatus(validation));
        entity.setValidatedDigest(validation == null ? null : validation.validatedDigest());
        entity.setValidationSummaryPayload(json.validationPayload(validation));
        entity.setValidatedAt(validation == null ? null : validation.validatedAt());
    }

    private static void writeAudit(BiDatasetVersionEntity entity, BiVersionAudit audit) {
        entity.setCreatedBy(audit.createdBy());
        entity.setUpdatedByType(audit.updatedByType().name());
        entity.setUpdatedBy(audit.updatedBy());
        entity.setPublishedBy(audit.publishedBy());
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setPublishedAt(audit.publishedAt());
    }

    private static BiVersionAudit audit(BiDatasetVersionEntity entity) {
        return new BiVersionAudit(
                entity.getCreatedBy(), entity.getPublishedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getPublishedAt(),
                BiMaintenanceActorType.valueOf(entity.getUpdatedByType()), entity.getUpdatedBy());
    }

    private record BindingPayload(
            String parameterName,
            String bindingType,
            BiPersistenceJson.ScalarPayload fixedValue,
            String viewerFilterKey,
            boolean required,
            BiPersistenceJson.ScalarPayload defaultValue
    ) {
    }
}
