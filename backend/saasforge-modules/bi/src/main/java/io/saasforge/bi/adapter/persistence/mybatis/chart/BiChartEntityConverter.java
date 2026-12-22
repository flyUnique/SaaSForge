package io.saasforge.bi.adapter.persistence.mybatis.chart;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiPersistenceJson;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiMaintenanceActorType;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.common.id.MybatisPlusIdGenerator;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class BiChartEntityConverter {

    public String installationContent(io.saasforge.bi.application.release.BiPortableContent.Chart content) {
        return json.write(content,"portableContent");
    }

    public io.saasforge.bi.application.release.BiPortableContent.Chart installationContent(String content) {
        return json.read(content,io.saasforge.bi.application.release.BiPortableContent.Chart.class,"portableContent");
    }

    private final BiPersistenceJson json;

    public BiChartEntityConverter(ObjectMapper objectMapper) {
        this.json = new BiPersistenceJson(objectMapper);
    }

    public BiChartEntity toEntity(BiChart chart) {
        Objects.requireNonNull(chart, "chart");
        BiChartEntity entity = new BiChartEntity();
        entity.setId(chart.id());
        entity.setAppId(chart.appId());
        entity.setChartCode(chart.code());
        entity.setChartName(chart.name());
        entity.setDescription(chart.description());
        entity.setCurrentPublishedVersionId(chart.currentPublishedVersionId());
        entity.setEnabled(chart.enabled());
        entity.setCreatedBy(chart.createdBy());
        entity.setUpdatedBy(chart.updatedBy());
        entity.setCreatedAt(chart.createdAt());
        entity.setUpdatedAt(chart.updatedAt());
        entity.setVersionNo(chart.versionNo());
        return entity;
    }

    public BiChart toDomain(BiChartEntity entity) {
        Objects.requireNonNull(entity, "entity");
        return new BiChart(
                entity.getId(), entity.getAppId(), entity.getChartCode(), entity.getChartName(),
                entity.getDescription(), entity.getCurrentPublishedVersionId(), entity.isEnabled(),
                entity.getCreatedBy(), entity.getUpdatedBy(), entity.getCreatedAt(),
                entity.getUpdatedAt(), entity.getVersionNo());
    }

    public BiChartVersionEntity toEntity(BiChartVersion version) {
        Objects.requireNonNull(version, "version");
        BiChartVersionEntity entity = new BiChartVersionEntity();
        entity.setId(version.versionId());
        entity.setAppId(version.appId());
        entity.setChartId(version.chartId());
        entity.setRevisionNo(version.revisionNo());
        entity.setStatus(version.status().name());
        entity.setContentDigest(version.contentDigest());
        writeValidation(entity, version.validation());
        writeAudit(entity, version.audit());
        entity.setVersionNo(version.versionNo());
        entity.setDatasetVersionId(version.datasetVersionId());
        entity.setChartType(version.chartType().name());
        entity.setSortPayload(version.sort() == null
                ? "{}" : json.write(version.sort(), "sortPayload"));
        entity.setTopN(version.topN());
        entity.setStylePayload(json.write(version.style(), "stylePayload"));
        return entity;
    }

    public List<BiChartDimensionBindingEntity> toDimensionEntities(BiChartVersion version) {
        return version.dimensionBindings().stream().map(binding -> {
            BiChartDimensionBindingEntity entity = new BiChartDimensionBindingEntity();
            entity.setId(MybatisPlusIdGenerator.nextId());
            entity.setAppId(version.appId());
            entity.setChartVersionId(version.versionId());
            entity.setDatasetVersionId(version.datasetVersionId());
            entity.setDimensionVersionId(binding.dimensionVersionId());
            entity.setBindingRole(binding.role().name());
            entity.setOrderNo(binding.orderNo());
            entity.setTimeGranularity(binding.timeGranularity() == null
                    ? null : binding.timeGranularity().name());
            entity.setCreatedAt(version.audit().updatedAt());
            entity.setUpdatedAt(version.audit().updatedAt());
            return entity;
        }).toList();
    }

    public List<BiChartMetricBindingEntity> toMetricEntities(BiChartVersion version) {
        return version.metricBindings().stream().map(binding -> {
            BiChartMetricBindingEntity entity = new BiChartMetricBindingEntity();
            entity.setId(MybatisPlusIdGenerator.nextId());
            entity.setAppId(version.appId());
            entity.setChartVersionId(version.versionId());
            entity.setDatasetVersionId(version.datasetVersionId());
            entity.setMetricVersionId(binding.metricVersionId());
            entity.setBindingRole(binding.role().name());
            entity.setOrderNo(binding.orderNo());
            entity.setCreatedAt(version.audit().updatedAt());
            entity.setUpdatedAt(version.audit().updatedAt());
            return entity;
        }).toList();
    }

    public BiChartVersion toDomain(
            BiChartVersionEntity entity,
            List<BiChartDimensionBindingEntity> dimensions,
            List<BiChartMetricBindingEntity> metrics
    ) {
        Objects.requireNonNull(entity, "entity");
        BiValidationResult validation = json.validation(
                entity.getValidationStatus(), entity.getValidatedDigest(),
                entity.getValidationSummaryPayload(), entity.getValidatedAt());
        List<BiChartDimensionBinding> dimensionBindings = dimensions.stream()
                .sorted(Comparator.comparingInt(BiChartDimensionBindingEntity::getOrderNo)
                        .thenComparing(BiChartDimensionBindingEntity::getId))
                .map(item -> new BiChartDimensionBinding(
                        item.getDimensionVersionId(),
                        json.enumeration(item.getBindingRole(),
                                BiChartDimensionRole.class, "bindingRole"),
                        item.getOrderNo(), item.getTimeGranularity() == null ? null
                        : json.enumeration(item.getTimeGranularity(),
                                TimeGranularity.class, "timeGranularity")))
                .toList();
        List<BiChartMetricBinding> metricBindings = metrics.stream()
                .sorted(Comparator.comparingInt(BiChartMetricBindingEntity::getOrderNo)
                        .thenComparing(BiChartMetricBindingEntity::getId))
                .map(item -> new BiChartMetricBinding(
                        item.getMetricVersionId(),
                        json.enumeration(item.getBindingRole(),
                                BiChartMetricRole.class, "bindingRole"),
                        item.getOrderNo()))
                .toList();
        BiChartSort sort = readSort(entity.getSortPayload());
        BiChartStyle style = readStyle(entity.getStylePayload());
        return new BiChartVersion(
                entity.getId(), entity.getAppId(), entity.getChartId(), entity.getRevisionNo(),
                json.enumeration(entity.getStatus(), BiVersionStatus.class, "status"),
                entity.getDatasetVersionId(),
                json.enumeration(entity.getChartType(), BiChartType.class, "chartType"),
                dimensionBindings, metricBindings, sort, entity.getTopN(),
                style, entity.getContentDigest(), validation,
                new BiVersionAudit(
                        entity.getCreatedBy(), entity.getPublishedBy(), entity.getCreatedAt(),
                        entity.getUpdatedAt(), entity.getPublishedAt(),
                        BiMaintenanceActorType.valueOf(entity.getUpdatedByType()), entity.getUpdatedBy()), entity.getVersionNo());
    }

    private BiChartSort readSort(String value) {
        String canonical = json.canonicalObject(value, "sortPayload");
        if ("{}".equals(canonical)) {
            return null;
        }
        return json.read(canonical, BiChartSort.class, "sortPayload");
    }

    private BiChartStyle readStyle(String value) {
        String canonical = json.canonicalObject(value, "stylePayload");
        if ("{}".equals(canonical)) {
            return BiChartStyle.defaults();
        }
        return json.read(canonical, BiChartStyle.class, "stylePayload");
    }

    void writeValidation(BiChartVersionEntity entity, BiValidationResult validation) {
        entity.setValidationStatus(json.validationStatus(validation));
        entity.setValidatedDigest(validation == null ? null : validation.validatedDigest());
        entity.setValidationSummaryPayload(json.validationPayload(validation));
        entity.setValidatedAt(validation == null ? null : validation.validatedAt());
    }

    private static void writeAudit(BiChartVersionEntity entity, BiVersionAudit audit) {
        entity.setCreatedBy(audit.createdBy());
        entity.setUpdatedByType(audit.updatedByType().name());
        entity.setUpdatedBy(audit.updatedBy());
        entity.setPublishedBy(audit.publishedBy());
        entity.setCreatedAt(audit.createdAt());
        entity.setUpdatedAt(audit.updatedAt());
        entity.setPublishedAt(audit.publishedAt());
    }
    public record CachedChildren(List<BiChartDimensionBinding> dimensions, List<BiChartMetricBinding> metrics) {
        public CachedChildren { dimensions = List.copyOf(dimensions); metrics = List.copyOf(metrics); }
    }
    public String childrenPayload(BiChartVersion version) {
        return json.write(new CachedChildren(version.dimensionBindings(), version.metricBindings()), "chartChildren");
    }
    public BiChartVersion toCachedDomain(BiChartVersionEntity entity) {
        var children = json.read(entity.getChildrenPayload(), CachedChildren.class, "chartChildren");
        var header = toDomain(entity, List.of(), List.of());
        return new BiChartVersion(header.versionId(), header.appId(), header.chartId(), header.revisionNo(), header.status(),
                header.datasetVersionId(), header.chartType(), children.dimensions(), children.metrics(), header.sort(), header.topN(),
                header.style(), header.contentDigest(), header.validation(), header.audit(), header.versionNo());
    }
}
