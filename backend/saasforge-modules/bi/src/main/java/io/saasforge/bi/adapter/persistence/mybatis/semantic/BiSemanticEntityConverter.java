package io.saasforge.bi.adapter.persistence.mybatis.semantic;

import io.saasforge.bi.application.release.BiPortableContent;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiPersistenceJson;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiMaintenanceActorType;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.List;
import java.util.Objects;

public final class BiSemanticEntityConverter {

    private final BiPersistenceJson json;

    public String writeInstalledDimensionContent(BiPortableContent.Dimension value) {
        return json.write(value, "portableContent");
    }

    public BiPortableContent.Dimension readInstalledDimensionContent(String value) {
        return json.read(value, BiPortableContent.Dimension.class, "portableContent");
    }

    public String writeInstalledMetricContent(BiPortableContent.Metric value) {
        return json.write(value, "portableContent");
    }

    public BiPortableContent.Metric readInstalledMetricContent(String value) {
        return json.read(value, BiPortableContent.Metric.class, "portableContent");
    }

    public BiSemanticEntityConverter(ObjectMapper objectMapper) {
        this.json = new BiPersistenceJson(objectMapper);
    }

    public BiDimensionEntity toEntity(BiDimension dimension) {
        Objects.requireNonNull(dimension, "dimension");
        BiDimensionEntity entity = new BiDimensionEntity();
        entity.setId(dimension.id());
        entity.setAppId(dimension.appId());
        entity.setDatasetId(dimension.datasetId());
        entity.setDimensionCode(dimension.code());
        entity.setDimensionName(dimension.name());
        entity.setDescription(dimension.description());
        entity.setCurrentPublishedVersionId(dimension.currentPublishedVersionId());
        entity.setEnabled(dimension.enabled());
        entity.setCreatedBy(dimension.createdBy());
        entity.setUpdatedBy(dimension.updatedBy());
        entity.setCreatedAt(dimension.createdAt());
        entity.setUpdatedAt(dimension.updatedAt());
        entity.setVersionNo(dimension.versionNo());
        return entity;
    }

    public BiDimension toDomain(BiDimensionEntity entity) {
        Objects.requireNonNull(entity, "entity");
        return new BiDimension(
                entity.getId(), entity.getAppId(), entity.getDatasetId(),
                entity.getDimensionCode(), entity.getDimensionName(), entity.getDescription(),
                entity.getCurrentPublishedVersionId(), entity.isEnabled(), entity.getCreatedBy(),
                entity.getUpdatedBy(), entity.getCreatedAt(), entity.getUpdatedAt(),
                entity.getVersionNo());
    }

    public BiMetricEntity toEntity(BiMetric metric) {
        Objects.requireNonNull(metric, "metric");
        BiMetricEntity entity = new BiMetricEntity();
        entity.setId(metric.id());
        entity.setAppId(metric.appId());
        entity.setDatasetId(metric.datasetId());
        entity.setMetricCode(metric.code());
        entity.setMetricName(metric.name());
        entity.setDescription(metric.description());
        entity.setCurrentPublishedVersionId(metric.currentPublishedVersionId());
        entity.setEnabled(metric.enabled());
        entity.setCreatedBy(metric.createdBy());
        entity.setUpdatedBy(metric.updatedBy());
        entity.setCreatedAt(metric.createdAt());
        entity.setUpdatedAt(metric.updatedAt());
        entity.setVersionNo(metric.versionNo());
        return entity;
    }

    public BiMetric toDomain(BiMetricEntity entity) {
        Objects.requireNonNull(entity, "entity");
        return new BiMetric(
                entity.getId(), entity.getAppId(), entity.getDatasetId(), entity.getMetricCode(),
                entity.getMetricName(), entity.getDescription(), entity.getCurrentPublishedVersionId(),
                entity.isEnabled(), entity.getCreatedBy(), entity.getUpdatedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getVersionNo());
    }

    public BiDimensionVersionEntity toEntity(BiDimensionVersion version) {
        Objects.requireNonNull(version, "version");
        BiDimensionVersionEntity entity = new BiDimensionVersionEntity();
        entity.setId(version.versionId());
        entity.setAppId(version.appId());
        entity.setDimensionId(version.dimensionId());
        entity.setRevisionNo(version.revisionNo());
        entity.setStatus(version.status().name());
        entity.setContentDigest(version.contentDigest());
        writeValidation(entity, version.validation());
        writeAudit(entity, version.audit());
        entity.setVersionNo(version.versionNo());
        entity.setDatasetId(version.datasetId());
        entity.setDatasetVersionId(version.datasetVersionId());
        entity.setSourceColumn(version.sourceColumn());
        entity.setValueType(version.valueType().name());
        entity.setSemanticType(version.semanticType().name());
        entity.setTimeGranularityPayload(json.write(
                version.timeGranularities().stream().map(Enum::name).toList(),
                "timeGranularityPayload"));
        entity.setAnalysisTimeZone(version.analysisTimeZone());
        entity.setTemporalSemantics(version.temporalSemantics().name());
        entity.setAllowedFilterOpsPayload(json.write(
                version.allowedFilterOperators().stream().map(Enum::name).toList(),
                "allowedFilterOpsPayload"));
        entity.setFormatPayload(json.write(
                new DimensionFormat(version.nullLabel(), version.displayFormat()), "formatPayload"));
        entity.setDefaultSort(version.defaultSort());
        return entity;
    }

    public BiDimensionVersion toDomain(BiDimensionVersionEntity entity) {
        Objects.requireNonNull(entity, "entity");
        DimensionFormat format = json.read(entity.getFormatPayload(),
                DimensionFormat.class, "formatPayload");
        List<String> granularities = json.readList(
                entity.getTimeGranularityPayload(), new TypeReference<>() { },
                "timeGranularityPayload");
        List<String> operators = json.readList(
                entity.getAllowedFilterOpsPayload(), new TypeReference<>() { },
                "allowedFilterOpsPayload");
        BiValidationResult validation = json.validation(
                entity.getValidationStatus(), entity.getValidatedDigest(),
                entity.getValidationSummaryPayload(), entity.getValidatedAt());
        return new BiDimensionVersion(
                entity.getId(), entity.getAppId(), entity.getDimensionId(), entity.getRevisionNo(),
                json.enumeration(entity.getStatus(), BiVersionStatus.class, "status"),
                entity.getDatasetId(), entity.getDatasetVersionId(), entity.getSourceColumn(),
                json.enumeration(entity.getValueType(), DimensionValueType.class, "valueType"),
                json.enumeration(entity.getSemanticType(), DimensionSemanticType.class, "semanticType"),
                granularities.stream().map(value -> json.enumeration(
                        value, TimeGranularity.class, "timeGranularityPayload")).toList(),
                entity.getAnalysisTimeZone(),
                json.enumeration(entity.getTemporalSemantics(),
                        TemporalSemantics.class, "temporalSemantics"),
                operators.stream().map(value -> json.enumeration(
                        value, DimensionFilterOperator.class, "allowedFilterOpsPayload")).toList(),
                format.nullLabel(), format.displayFormat(), entity.getDefaultSort(),
                entity.getContentDigest(), validation, audit(entity), entity.getVersionNo());
    }

    public BiMetricVersionEntity toEntity(BiMetricVersion version) {
        Objects.requireNonNull(version, "version");
        BiMetricVersionEntity entity = new BiMetricVersionEntity();
        entity.setId(version.versionId());
        entity.setAppId(version.appId());
        entity.setMetricId(version.metricId());
        entity.setRevisionNo(version.revisionNo());
        entity.setStatus(version.status().name());
        entity.setContentDigest(version.contentDigest());
        writeValidation(entity, version.validation());
        writeAudit(entity, version.audit());
        entity.setVersionNo(version.versionNo());
        entity.setDatasetId(version.datasetId());
        entity.setDatasetVersionId(version.datasetVersionId());
        entity.setSourceColumn(version.sourceColumn());
        entity.setAggregation(version.aggregation().name());
        entity.setResultType(version.resultType().name());
        entity.setFormatPayload(json.write(
                new MetricFormat(version.displayFormat(), version.currencyOrUnit()), "formatPayload"));
        entity.setEmptyValuePolicy(version.emptyValuePolicy().name());
        return entity;
    }

    public BiMetricVersion toDomain(BiMetricVersionEntity entity) {
        Objects.requireNonNull(entity, "entity");
        MetricFormat format = json.read(entity.getFormatPayload(), MetricFormat.class, "formatPayload");
        BiValidationResult validation = json.validation(
                entity.getValidationStatus(), entity.getValidatedDigest(),
                entity.getValidationSummaryPayload(), entity.getValidatedAt());
        return new BiMetricVersion(
                entity.getId(), entity.getAppId(), entity.getMetricId(), entity.getRevisionNo(),
                json.enumeration(entity.getStatus(), BiVersionStatus.class, "status"),
                entity.getDatasetId(), entity.getDatasetVersionId(), entity.getSourceColumn(),
                json.enumeration(entity.getAggregation(), MetricAggregation.class, "aggregation"),
                json.enumeration(entity.getResultType(), DimensionValueType.class, "resultType"),
                format.displayFormat(), format.currencyOrUnit(),
                json.enumeration(entity.getEmptyValuePolicy(),
                        MetricEmptyValuePolicy.class, "emptyValuePolicy"),
                entity.getContentDigest(), validation, audit(entity), entity.getVersionNo());
    }

    void writeValidation(BiDimensionVersionEntity entity, BiValidationResult validation) {
        entity.setValidationStatus(json.validationStatus(validation));
        entity.setValidatedDigest(validation == null ? null : validation.validatedDigest());
        entity.setValidationSummaryPayload(json.validationPayload(validation));
        entity.setValidatedAt(validation == null ? null : validation.validatedAt());
    }

    void writeValidation(BiMetricVersionEntity entity, BiValidationResult validation) {
        entity.setValidationStatus(json.validationStatus(validation));
        entity.setValidatedDigest(validation == null ? null : validation.validatedDigest());
        entity.setValidationSummaryPayload(json.validationPayload(validation));
        entity.setValidatedAt(validation == null ? null : validation.validatedAt());
    }

    private static void writeAudit(BiDimensionVersionEntity entity, BiVersionAudit audit) {
        entity.setCreatedBy(audit.createdBy());
        entity.setUpdatedByType(audit.updatedByType().name());
        entity.setUpdatedBy(audit.updatedBy());
        entity.setPublishedBy(audit.publishedBy());
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setPublishedAt(audit.publishedAt());
    }

    private static void writeAudit(BiMetricVersionEntity entity, BiVersionAudit audit) {
        entity.setCreatedBy(audit.createdBy());
        entity.setUpdatedByType(audit.updatedByType().name());
        entity.setUpdatedBy(audit.updatedBy());
        entity.setPublishedBy(audit.publishedBy());
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setPublishedAt(audit.publishedAt());
    }

    private static BiVersionAudit audit(BiDimensionVersionEntity entity) {
        return new BiVersionAudit(
                entity.getCreatedBy(), entity.getPublishedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getPublishedAt(),
                BiMaintenanceActorType.valueOf(entity.getUpdatedByType()), entity.getUpdatedBy());
    }

    private static BiVersionAudit audit(BiMetricVersionEntity entity) {
        return new BiVersionAudit(
                entity.getCreatedBy(), entity.getPublishedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getPublishedAt(),
                BiMaintenanceActorType.valueOf(entity.getUpdatedByType()), entity.getUpdatedBy());
    }

    private record DimensionFormat(String nullLabel, String displayFormat) {
    }

    private record MetricFormat(String displayFormat, String currencyOrUnit) {
    }
}
