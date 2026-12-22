package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiPersistenceJson;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererType;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiMaintenanceActorType;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.common.id.MybatisPlusIdGenerator;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

public final class BiDashboardEntityConverter {
    public String installationContent(io.saasforge.bi.application.release.BiPortableContent.Dashboard content) {
        return json.write(content,"portableContent");
    }
    public io.saasforge.bi.application.release.BiPortableContent.Dashboard installationContent(String content) {
        return json.read(content,io.saasforge.bi.application.release.BiPortableContent.Dashboard.class,"portableContent");
    }


    private final BiPersistenceJson json;

    public BiDashboardEntityConverter(ObjectMapper objectMapper) {
        this.json = new BiPersistenceJson(objectMapper);
    }

    public BiDashboardEntity toEntity(BiDashboard dashboard) {
        Objects.requireNonNull(dashboard, "dashboard");
        BiDashboardEntity entity = new BiDashboardEntity();
        entity.setId(dashboard.id());
        entity.setAppId(dashboard.appId());
        entity.setDashboardCode(dashboard.code());
        entity.setDashboardName(dashboard.name());
        entity.setDescription(dashboard.description());
        entity.setCurrentPublishedVersionId(dashboard.currentPublishedVersionId());
        entity.setEnabled(dashboard.enabled());
        entity.setDefault(dashboard.isDefault());
        entity.setDisplayOrder(dashboard.displayOrder());
        entity.setCreatedBy(dashboard.createdBy());
        entity.setUpdatedBy(dashboard.updatedBy());
        entity.setCreatedAt(dashboard.createdAt());
        entity.setUpdatedAt(dashboard.updatedAt());
        entity.setVersionNo(dashboard.versionNo());
        return entity;
    }

    public BiDashboard toDomain(BiDashboardEntity entity) {
        Objects.requireNonNull(entity, "entity");
        return new BiDashboard(
                entity.getId(), entity.getAppId(), entity.getDashboardCode(),
                entity.getDashboardName(), entity.getDescription(),
                entity.getCurrentPublishedVersionId(), entity.isEnabled(), entity.isDefault(),
                entity.getDisplayOrder(), entity.getCreatedBy(), entity.getUpdatedBy(),
                entity.getCreatedAt(), entity.getUpdatedAt(), entity.getVersionNo());
    }

    public BiDashboardVersionEntity toEntity(BiDashboardVersion version) {
        Objects.requireNonNull(version, "version");
        BiDashboardVersionEntity entity = new BiDashboardVersionEntity();
        entity.setId(version.versionId());
        entity.setAppId(version.appId());
        entity.setDashboardId(version.dashboardId());
        entity.setRevisionNo(version.revisionNo());
        entity.setStatus(version.status().name());
        entity.setContentDigest(version.contentDigest());
        writeValidation(entity, version.validation());
        entity.setCreatedBy(version.audit().createdBy());
        entity.setUpdatedByType(version.audit().updatedByType().name());
        entity.setUpdatedBy(version.audit().updatedBy());
        entity.setPublishedBy(version.audit().publishedBy());
        entity.setCreatedAt(version.audit().createdAt());
        entity.setUpdatedAt(version.audit().updatedAt());
        entity.setPublishedAt(version.audit().publishedAt());
        entity.setVersionNo(version.versionNo());
        entity.setTitle(version.title());
        entity.setSubtitle(version.subtitle());
        entity.setDescription(version.description());
        entity.setViewPermissionCode(version.viewPermissionCode());
        entity.setRendererType(version.rendererSpec().rendererType().name());
        entity.setRendererKey(version.rendererSpec().rendererKey());
        entity.setRendererConfigPayload(version.rendererSpec().rendererConfigPayload());
        entity.setGridColumns(version.gridColumns());
        entity.setRowHeight(version.rowHeight());
        entity.setGridGap(version.gridGap());
        return entity;
    }

    public List<BiDashboardWidgetEntity> toWidgetEntities(BiDashboardVersion version) {
        List<BiDashboardWidget> source = version.widgets();
        java.util.ArrayList<BiDashboardWidgetEntity> result = new java.util.ArrayList<>(source.size());
        for (int index = 0; index < source.size(); index++) {
            BiDashboardWidget widget = source.get(index);
            BiDashboardWidgetEntity entity = new BiDashboardWidgetEntity();
            entity.setId(MybatisPlusIdGenerator.nextId());
            entity.setAppId(version.appId());
            entity.setDashboardVersionId(version.versionId());
            entity.setWidgetKey(widget.widgetKey());
            entity.setChartVersionId(widget.chartVersionId());
            entity.setX(widget.x());
            entity.setY(widget.y());
            entity.setW(widget.w());
            entity.setH(widget.h());
            entity.setMinW(widget.minW());
            entity.setMinH(widget.minH());
            entity.setTitleOverride(widget.titleOverride());
            entity.setVisible(widget.visible());
            entity.setRefreshSeconds(widget.refreshSeconds());
            entity.setOrderNo(index);
            entity.setCreatedAt(version.audit().updatedAt());
            entity.setUpdatedAt(version.audit().updatedAt());
            result.add(entity);
        }
        return List.copyOf(result);
    }

    public List<BiDashboardFilterEntity> toFilterEntities(BiDashboardVersion version) {
        List<BiDashboardFilter> source = version.filters();
        java.util.ArrayList<BiDashboardFilterEntity> result = new java.util.ArrayList<>(source.size());
        for (int index = 0; index < source.size(); index++) {
            BiDashboardFilter filter = source.get(index);
            BiDashboardFilterEntity entity = new BiDashboardFilterEntity();
            entity.setId(MybatisPlusIdGenerator.nextId());
            entity.setAppId(version.appId());
            entity.setDashboardVersionId(version.versionId());
            entity.setFilterKey(filter.filterKey());
            entity.setLabel(filter.label());
            entity.setValueType(filter.valueType().name());
            entity.setFilterOperator(filter.operator().name());
            entity.setRequired(filter.required());
            entity.setDefaultValuePayload(filter.defaultValue() == null ? null
                    : json.write(json.scalarPayload(filter.defaultValue()), "defaultValuePayload"));
            entity.setOrderNo(index);
            entity.setCreatedAt(version.audit().updatedAt());
            entity.setUpdatedAt(version.audit().updatedAt());
            result.add(entity);
        }
        return List.copyOf(result);
    }

    public List<BiDashboardFilterBindingEntity> toBindingEntities(
            BiDashboardVersion version,
            List<BiDashboardWidgetEntity> widgets,
            List<BiDashboardFilterEntity> filters,
            Function<Long, Long> chartDatasetResolver
    ) {
        Map<String, Long> widgetIds = new HashMap<>();
        widgets.forEach(widget -> widgetIds.put(widget.getWidgetKey(), widget.getId()));
        Map<String, Long> filterIds = new HashMap<>();
        filters.forEach(filter -> filterIds.put(filter.getFilterKey(), filter.getId()));
        return version.filterBindings().stream().map(binding -> {
            BiDashboardFilterBindingEntity entity = new BiDashboardFilterBindingEntity();
            entity.setId(MybatisPlusIdGenerator.nextId());
            entity.setAppId(version.appId());
            entity.setDashboardVersionId(version.versionId());
            entity.setDashboardFilterId(requireMapped(filterIds, binding.filterKey(), "filter"));
            entity.setDashboardWidgetId(requireMapped(widgetIds, binding.widgetKey(), "widget"));
            entity.setChartVersionId(binding.chartVersionId());
            entity.setDatasetVersionId(Objects.requireNonNull(
                    chartDatasetResolver.apply(binding.chartVersionId()),
                    "chart Dataset version is required"));
            entity.setDimensionVersionId(binding.dimensionVersionId());
            entity.setQueryParameterName(binding.queryParameterName());
            entity.setCreatedAt(version.audit().updatedAt());
            entity.setUpdatedAt(version.audit().updatedAt());
            return entity;
        }).toList();
    }

    public BiDashboardVersion toDomain(
            BiDashboardVersionEntity entity,
            List<BiDashboardWidgetEntity> widgets,
            List<BiDashboardFilterEntity> filters,
            List<BiDashboardFilterBindingEntity> bindings
    ) {
        Objects.requireNonNull(entity, "entity");
        List<BiDashboardWidgetEntity> orderedWidgets = widgets.stream()
                .sorted(Comparator.comparingInt(BiDashboardWidgetEntity::getOrderNo)
                        .thenComparing(BiDashboardWidgetEntity::getId)).toList();
        List<BiDashboardFilterEntity> orderedFilters = filters.stream()
                .sorted(Comparator.comparingInt(BiDashboardFilterEntity::getOrderNo)
                        .thenComparing(BiDashboardFilterEntity::getId)).toList();
        Map<Long, String> widgetKeys = new HashMap<>();
        orderedWidgets.forEach(widget -> widgetKeys.put(widget.getId(), widget.getWidgetKey()));
        Map<Long, String> filterKeys = new HashMap<>();
        orderedFilters.forEach(filter -> filterKeys.put(filter.getId(), filter.getFilterKey()));
        BiValidationResult validation = json.validation(
                entity.getValidationStatus(), entity.getValidatedDigest(),
                entity.getValidationSummaryPayload(), entity.getValidatedAt());
        BiDashboardRendererSpec rendererSpec = rendererSpec(
                entity.getRendererType(), entity.getRendererKey(),
                entity.getRendererConfigPayload());
        return new BiDashboardVersion(
                entity.getId(), entity.getAppId(), entity.getDashboardId(), entity.getRevisionNo(),
                json.enumeration(entity.getStatus(), BiVersionStatus.class, "status"),
                entity.getTitle(), entity.getSubtitle(), entity.getDescription(),
                entity.getViewPermissionCode(), rendererSpec, entity.getGridColumns(),
                entity.getRowHeight(), entity.getGridGap(),
                orderedWidgets.stream().map(widget -> new BiDashboardWidget(
                        widget.getWidgetKey(), widget.getChartVersionId(), widget.getX(),
                        widget.getY(), widget.getW(), widget.getH(), widget.getMinW(),
                        widget.getMinH(), widget.getTitleOverride(), widget.isVisible(),
                        widget.getRefreshSeconds())).toList(),
                orderedFilters.stream().map(filter -> new BiDashboardFilter(
                        filter.getFilterKey(), filter.getLabel(),
                        json.enumeration(filter.getValueType(), DimensionValueType.class, "valueType"),
                        json.enumeration(filter.getFilterOperator(),
                                DimensionFilterOperator.class, "filterOperator"),
                        filter.isRequired(), filter.getDefaultValuePayload() == null ? null
                        : json.scalar(json.read(filter.getDefaultValuePayload(),
                                BiPersistenceJson.ScalarPayload.class, "defaultValuePayload"),
                                "defaultValuePayload"))).toList(),
                bindings.stream().sorted(Comparator.comparing(BiDashboardFilterBindingEntity::getId))
                        .map(binding -> new BiDashboardFilterBinding(
                                requireMapped(filterKeys, binding.getDashboardFilterId(), "filter"),
                                requireMapped(widgetKeys, binding.getDashboardWidgetId(), "widget"),
                                binding.getChartVersionId(), binding.getDimensionVersionId(),
                                binding.getQueryParameterName())).toList(),
                entity.getContentDigest(), validation,
                new BiVersionAudit(
                        entity.getCreatedBy(), entity.getPublishedBy(), entity.getCreatedAt(),
                        entity.getUpdatedAt(), entity.getPublishedAt(),
                        BiMaintenanceActorType.valueOf(entity.getUpdatedByType()), entity.getUpdatedBy()), entity.getVersionNo());
    }

    private BiDashboardRendererSpec rendererSpec(
            String rendererType,
            String rendererKey,
            String rendererConfigPayload
    ) {
        if (rendererType == null && rendererKey == null && rendererConfigPayload == null) {
            return BiDashboardRendererSpec.grid();
        }
        BiDashboardRendererType type = json.enumeration(
                rendererType, BiDashboardRendererType.class, "rendererType");
        return new BiDashboardRendererSpec(
                type, rendererKey,
                rendererConfigPayload == null ? null
                        : json.canonicalObject(rendererConfigPayload, "rendererConfigPayload"));
    }

    public void writeValidation(BiDashboardVersionEntity entity, BiValidationResult validation) {
        entity.setValidationStatus(json.validationStatus(validation));
        entity.setValidatedDigest(validation == null ? null : validation.validatedDigest());
        entity.setValidationSummaryPayload(json.validationPayload(validation));
        entity.setValidatedAt(validation == null ? null : validation.validatedAt());
    }

    private static <K, V> V requireMapped(Map<K, V> values, K key, String target) {
        V value = values.get(key);
        if (value == null) {
            throw new IllegalArgumentException("unknown Dashboard " + target + " key/id: " + key);
        }
        return value;
    }
    public record CachedFilter(String filterKey, String label, DimensionValueType valueType,
            DimensionFilterOperator operator, boolean required, BiPersistenceJson.ScalarPayload defaultValue) { }

    public record CachedChildren(List<BiDashboardWidget> widgets, List<CachedFilter> filters,
            List<BiDashboardFilterBinding> bindings) {
        public CachedChildren { widgets = List.copyOf(widgets); filters = List.copyOf(filters); bindings = List.copyOf(bindings); }
    }
    public String childrenPayload(BiDashboardVersion version) {
        return json.write(new CachedChildren(version.widgets(), version.filters().stream().map(filter -> new CachedFilter(
                filter.filterKey(), filter.label(), filter.valueType(), filter.operator(), filter.required(),
                filter.defaultValue() == null ? null : json.scalarPayload(filter.defaultValue()))).toList(),
                version.filterBindings()), "dashboardChildren");
    }
    public BiDashboardVersion toCachedDomain(BiDashboardVersionEntity entity) {
        var children = json.read(entity.getChildrenPayload(), CachedChildren.class, "dashboardChildren");
        var header = toDomain(entity, List.of(), List.of(), List.of());
        return new BiDashboardVersion(header.versionId(), header.appId(), header.dashboardId(), header.revisionNo(), header.status(),
                header.title(), header.subtitle(), header.description(), header.viewPermissionCode(), header.rendererSpec(),
                header.gridColumns(), header.rowHeight(), header.gridGap(), children.widgets(), children.filters().stream()
                        .map(filter -> new BiDashboardFilter(filter.filterKey(), filter.label(), filter.valueType(), filter.operator(),
                                filter.required(), filter.defaultValue() == null ? null : json.scalar(filter.defaultValue(), "dashboardDefaultValue")))
                        .toList(), children.bindings(),
                header.contentDigest(), header.validation(), header.audit(), header.versionNo());
    }
}
