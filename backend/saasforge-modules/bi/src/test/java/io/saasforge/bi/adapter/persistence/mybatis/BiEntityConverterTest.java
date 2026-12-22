package io.saasforge.bi.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticEntityConverter;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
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
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiEntityConverterTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-11T00:00:00Z");
    private static final Instant VALIDATED_AT = CREATED_AT.plusSeconds(30);
    private static final Instant PUBLISHED_AT = CREATED_AT.plusSeconds(60);
    private static final String DIGEST = "a".repeat(64);

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final BiDatasetEntityConverter datasetConverter = new BiDatasetEntityConverter(objectMapper);
    private final BiSemanticEntityConverter semanticConverter = new BiSemanticEntityConverter(objectMapper);
    private final BiChartEntityConverter chartConverter = new BiChartEntityConverter(objectMapper);
    private final BiDashboardEntityConverter dashboardConverter = new BiDashboardEntityConverter(objectMapper);

    @Test
    void datasetStableAndVersionRoundTripPreservesSchemasBindingsValidationAndAudit() {
        BiDataset stable = new BiDataset(
                101L, 1L, "SALES", "Sales", "Approved sales data", 111L, true,
                7L, 8L, CREATED_AT, PUBLISHED_AT, 3L);
        BiDatasetVersion version = new BiDatasetVersion(
                111L, 1L, 101L, 2, BiVersionStatus.PUBLISHED,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{\"type\":\"object\"}",
                "[{\"name\":\"value\",\"type\":\"integer\"}]",
                List.of(
                        new DatasetParameterBinding(
                                "from", DatasetParameterBindingType.FIXED,
                                new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")),
                                null, true, null),
                        new DatasetParameterBinding(
                                "region", DatasetParameterBindingType.VIEWER_FILTER,
                                null, "region", false,
                                new BiScalar(BiScalarType.STRING, "HK"))),
                "order", BiDataScopeEnforcement.SQL_GUARD, DIGEST,
                1000, 20, 180, DIGEST, validValidation(), publishedAudit(), 4L);

        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(stable))).isEqualTo(stable);
        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(version))).isEqualTo(version);

        BiDatasetVersionEntity jsonbNormalized = datasetConverter.toEntity(version);
        jsonbNormalized.setParameterSchemaSnapshot("{ \"type\" : \"object\" }");
        jsonbNormalized.setOutputSchemaSnapshot(
                "[{ \"type\" : \"integer\", \"name\" : \"value\" }]");
        BiDatasetVersion reloaded = datasetConverter.toDomain(jsonbNormalized);
        assertThat(reloaded).isEqualTo(version);
    }

    @Test
    void validationRoundTripIsStrictForAbsentValidAndInvalidStates() {
        BiDatasetVersion unvalidated = draftDataset(null);
        BiDatasetVersion invalid = draftDataset(new BiValidationResult(
                false, DIGEST,
                List.of(new BiValidationIssue("BI_INVALID", "Invalid output", "output")),
                VALIDATED_AT));

        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(unvalidated)).validation()).isNull();
        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(invalid)).validation())
                .isEqualTo(invalid.validation());
        assertThat(datasetConverter.toDomain(datasetConverter.toEntity(
                draftDataset(new BiValidationResult(true, DIGEST, List.of(), VALIDATED_AT))))
                .validation().valid()).isTrue();
    }

    @Test
    void semanticRoundTripPreservesStableDatasetOwnershipAndAllTypedFields() {
        BiDimension dimension = new BiDimension(
                401L, 1L, 101L, "CREATED_AT", "Created at", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
        BiDimensionVersion dimensionVersion = new BiDimensionVersion(
                411L, 1L, 401L, 1, BiVersionStatus.DRAFT, 101L, 111L, "created_at",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY, TimeGranularity.MONTH), "Asia/Hong_Kong",
                TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.BETWEEN),
                "Unknown", "yyyy-MM-dd", "ASC", DIGEST, null, draftAudit(), 0L);
        BiMetric metric = new BiMetric(
                501L, 1L, 101L, "REVENUE", "Revenue", null, null, false,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
        BiMetricVersion metricVersion = new BiMetricVersion(
                511L, 1L, 501L, 1, BiVersionStatus.DRAFT, 101L, 111L, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL,
                "#,##0.00", "HKD", MetricEmptyValuePolicy.ZERO,
                DIGEST, null, draftAudit(), 0L);

        assertThat(semanticConverter.toDomain(semanticConverter.toEntity(dimension))).isEqualTo(dimension);
        assertThat(semanticConverter.toDomain(semanticConverter.toEntity(dimensionVersion)))
                .isEqualTo(dimensionVersion);
        assertThat(semanticConverter.toDomain(semanticConverter.toEntity(metric))).isEqualTo(metric);
        assertThat(semanticConverter.toDomain(semanticConverter.toEntity(metricVersion)))
                .isEqualTo(metricVersion);
    }

    @Test
    void semanticZoneRoundTripAcceptsFrozenBaselineAndRejectsNewerDirtyValue() {
        BiDimensionVersion baseline = BiDimensionVersion.draft(
                412L, 1L, 401L, 1, 101L, 111L, "created_at",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Europe/London", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "ASC",
                7L, CREATED_AT);
        BiDimensionVersionEntity entity = semanticConverter.toEntity(baseline);

        BiDimensionVersion reloaded = semanticConverter.toDomain(entity);
        assertThat(reloaded).isEqualTo(baseline);
        assertThat(reloaded.recalculateContentDigest()).isEqualTo(baseline.contentDigest());

        entity.setAnalysisTimeZone("America/Coyhaique");
        assertThatThrownBy(() -> semanticConverter.toDomain(entity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("IANA Zone ID");
    }

    @Test
    void chartAggregateRoundTripPreservesBindingOrderAndPayloads() {
        BiChart stable = new BiChart(
                601L, 1L, "REVENUE_BY_MONTH", "Revenue by month", null,
                null, false, 7L, 7L, CREATED_AT, CREATED_AT, 0L);
        BiChartVersion version = new BiChartVersion(
                611L, 1L, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.LINE,
                List.of(
                        new BiChartDimensionBinding(
                                411L, BiChartDimensionRole.CATEGORY, 0, TimeGranularity.MONTH),
                        new BiChartDimensionBinding(
                                412L, BiChartDimensionRole.SERIES, 1, null)),
                List.of(
                        new BiChartMetricBinding(511L, BiChartMetricRole.VALUE, 0),
                        new BiChartMetricBinding(512L, BiChartMetricRole.VALUE, 1)),
                new BiChartSort(BiChartSortTarget.DIMENSION, 0,
                        BiSortDirection.ASC, BiNullOrder.LAST),
                12, new BiChartStyle(true, true, false, List.of("#112233"), 2,
                        "metric-card-grid", "经营指标说明", "数据来源：当前系统业务表实时统计",
                        "metric_name", "metric_value", 3, "人",
                        Map.of("注册客户数（今日）", "人"),
                        Map.of("注册客户数（今日）", "今日新增注册客户"),
                        Map.of()),
                DIGEST, null, draftAudit(), 2L);
        List<BiChartDimensionBindingEntity> dimensions = new ArrayList<>(
                chartConverter.toDimensionEntities(version));
        List<BiChartMetricBindingEntity> metrics = new ArrayList<>(
                chartConverter.toMetricEntities(version));
        Collections.reverse(dimensions);
        Collections.reverse(metrics);

        assertThat(chartConverter.toDomain(chartConverter.toEntity(stable))).isEqualTo(stable);
        assertThat(chartConverter.toDomain(
                chartConverter.toEntity(version),
                dimensions,
                metrics)).isEqualTo(version);
        assertThat(chartConverter.toDimensionEntities(version))
                .extracting(BiChartDimensionBindingEntity::getTimeGranularity)
                .containsExactly("MONTH", null);

        BiChartVersionEntity reorderedJson = chartConverter.toEntity(version);
        reorderedJson.setSortPayload(
                "{\"nullOrder\":\"LAST\",\"direction\":\"ASC\","
                        + "\"bindingOrder\":0,\"target\":\"DIMENSION\"}");
        reorderedJson.setStylePayload(
                "{\"decimalScale\":2,\"colors\":[\"#112233\"],\"labels\":false,"
                        + "\"tooltip\":true,\"legend\":true,"
                        + "\"presentation\":\"metric-card-grid\","
                        + "\"description\":\"经营指标说明\","
                        + "\"sourceLabel\":\"数据来源：当前系统业务表实时统计\","
                        + "\"labelColumn\":\"metric_name\","
                        + "\"valueColumn\":\"metric_value\","
                        + "\"columns\":3,"
                        + "\"unit\":\"人\","
                        + "\"unitByLabel\":{\"注册客户数（今日）\":\"人\"},"
                        + "\"hintByLabel\":{\"注册客户数（今日）\":\"今日新增注册客户\"},"
                        + "\"hintByCategory\":{}}");
        assertThat(chartConverter.toDomain(reorderedJson, dimensions, metrics).contentDigest())
                .isEqualTo(version.contentDigest());
    }

    @Test
    void dashboardAggregateRoundTripPreservesLayoutOrderAndBothBindingForms() {
        BiDashboard stable = new BiDashboard(
                701L, 1L, "OVERVIEW", "Overview", null, null, false, false, 5,
                7L, 7L, CREATED_AT, CREATED_AT, 0L);
        BiDashboardVersion version = dashboardVersion();
        List<BiDashboardWidgetEntity> widgets = dashboardConverter.toWidgetEntities(version);
        List<BiDashboardFilterEntity> filters = dashboardConverter.toFilterEntities(version);
        List<BiDashboardFilterBindingEntity> bindings = dashboardConverter.toBindingEntities(
                version, widgets, filters, chartId -> chartId == 611L ? 111L : 112L);

        assertThat(dashboardConverter.toDomain(dashboardConverter.toEntity(stable))).isEqualTo(stable);
        assertThat(dashboardConverter.toDomain(
                dashboardConverter.toEntity(version), widgets, filters, bindings))
                .isEqualTo(version);
        assertThat(bindings).extracting(BiDashboardFilterBindingEntity::getDatasetVersionId)
                .containsExactly(111L, 111L);
    }

    @Test
    void dashboardRendererRoundTripDefaultsGridAndCanonicalizesCustomConfig() {
        BiDashboardVersion grid = dashboardVersion();
        BiDashboardVersionEntity legacy = dashboardConverter.toEntity(grid);
        legacy.setRendererType(null);
        legacy.setRendererKey(null);
        legacy.setRendererConfigPayload(null);
        List<BiDashboardWidgetEntity> gridWidgets = dashboardConverter.toWidgetEntities(grid);
        List<BiDashboardFilterEntity> gridFilters = dashboardConverter.toFilterEntities(grid);
        List<BiDashboardFilterBindingEntity> gridBindings = dashboardConverter.toBindingEntities(
                grid, gridWidgets, gridFilters, chartId -> 111L);

        assertThat(dashboardConverter.toDomain(
                legacy,
                gridWidgets,
                gridFilters,
                gridBindings).rendererSpec())
                .isEqualTo(BiDashboardRendererSpec.grid());

        BiDashboardVersion custom = dashboardVersion(BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL",
                "{\"theme\":\"emerald\",\"sections\":[\"summary\",\"funnels\"]}"));
        BiDashboardVersionEntity customEntity = dashboardConverter.toEntity(custom);
        customEntity.setRendererConfigPayload(
                "{\"sections\":[\"summary\",\"funnels\"],\"theme\":\"emerald\"}");
        List<BiDashboardWidgetEntity> customWidgets = dashboardConverter.toWidgetEntities(custom);
        List<BiDashboardFilterEntity> customFilters = dashboardConverter.toFilterEntities(custom);
        List<BiDashboardFilterBindingEntity> customBindings = dashboardConverter.toBindingEntities(
                custom, customWidgets, customFilters, chartId -> 111L);

        BiDashboardVersion reloaded = dashboardConverter.toDomain(
                customEntity,
                customWidgets,
                customFilters,
                customBindings);

        assertThat(reloaded.rendererSpec()).isEqualTo(custom.rendererSpec());
        assertThat(reloaded.recalculateContentDigest()).isEqualTo(custom.contentDigest());
        assertThat(customEntity.getRendererType()).isEqualTo("CUSTOM");
        assertThat(customEntity.getRendererKey()).isEqualTo("SUMMARY_PANEL");
    }

    @Test
    void malformedJsonAndUnknownEnumsFailClosed() {
        BiDatasetVersionEntity malformedDataset = datasetConverter.toEntity(draftDataset(null));
        malformedDataset.setParameterBindingPayload("{");
        assertThatThrownBy(() -> datasetConverter.toDomain(malformedDataset))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("parameterBindingPayload");

        BiDatasetVersionEntity dataset = datasetConverter.toEntity(draftDataset(null));
        dataset.setDataScopeEnforcement("TRUST_CALLER");
        BiDatasetVersionEntity unknownScope = dataset;
        assertThatThrownBy(() -> datasetConverter.toDomain(unknownScope))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("dataScopeEnforcement");

        BiChartVersionEntity chart = chartConverter.toEntity(new BiChartVersion(
                611L, 1L, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.KPI,
                List.of(), List.of(), null, null,
                new BiChartStyle(false, true, false, List.of(), null),
                DIGEST, null, draftAudit(), 0L));
        chart.setChartType("SCRIPT");
        BiChartVersionEntity unknownChartType = chart;
        assertThatThrownBy(() -> chartConverter.toDomain(
                unknownChartType, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("chartType");

        chart = chartConverter.toEntity(new BiChartVersion(
                612L, 1L, 601L, 1, BiVersionStatus.DRAFT, 111L, BiChartType.KPI,
                List.of(), List.of(), null, null,
                new BiChartStyle(false, true, false, List.of(), null),
                DIGEST, null, draftAudit(), 0L));
        chart.setStylePayload("{\"legend\":false,\"unknown\":true}");
        BiChartVersionEntity invalidStyle = chart;
        assertThatThrownBy(() -> chartConverter.toDomain(
                invalidStyle, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stylePayload");

        BiDashboardVersionEntity dashboard = dashboardConverter.toEntity(dashboardVersion());
        List<BiDashboardFilterEntity> filters = dashboardConverter.toFilterEntities(dashboardVersion());
        filters.getFirst().setDefaultValuePayload("{\"type\":\"CLASS\",\"value\":\"x\"}");
        BiDashboardVersionEntity invalidDashboardFilter = dashboard;
        assertThatThrownBy(() -> dashboardConverter.toDomain(
                invalidDashboardFilter, dashboardConverter.toWidgetEntities(dashboardVersion()),
                filters, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("defaultValuePayload");

        dashboard = dashboardConverter.toEntity(dashboardVersion());
        dashboard.setRendererType("SCRIPT");
        BiDashboardVersionEntity invalidRendererType = dashboard;
        assertThatThrownBy(() -> dashboardConverter.toDomain(
                invalidRendererType,
                dashboardConverter.toWidgetEntities(dashboardVersion()),
                dashboardConverter.toFilterEntities(dashboardVersion()),
                List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rendererType");

        dashboard = dashboardConverter.toEntity(dashboardVersion(
                BiDashboardRendererSpec.custom("SUMMARY_PANEL", "{}")));
        dashboard.setRendererConfigPayload("[]");
        BiDashboardVersionEntity invalidRendererConfig = dashboard;
        assertThatThrownBy(() -> dashboardConverter.toDomain(
                invalidRendererConfig,
                dashboardConverter.toWidgetEntities(dashboardVersion()),
                dashboardConverter.toFilterEntities(dashboardVersion()),
                List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rendererConfigPayload");
    }

    private static BiDatasetVersion draftDataset(BiValidationResult validation) {
        return new BiDatasetVersion(
                111L, 1L, 101L, 1, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{}", "[{\"name\":\"value\",\"type\":\"integer\"}]", List.of(),
                "order", BiDataScopeEnforcement.SQL_GUARD,
                DIGEST, 100, 10, 180, DIGEST, validation, draftAudit(), 0L);
    }

    private static BiDashboardVersion dashboardVersion() {
        return dashboardVersion(BiDashboardRendererSpec.grid());
    }

    private static BiDashboardVersion dashboardVersion(BiDashboardRendererSpec rendererSpec) {
        return BiDashboardVersion.draft(
                711L, 1L, 701L, 1,
                "Operations overview", "Daily status", "Approved summary",
                "test:dashboard:view", rendererSpec, new DashboardLayout(12, 36, 8),
                List.of(
                        new BiDashboardWidget(
                                "sales", 611L, 0, 0, 6, 4, 3, 2, "Sales", true, 180),
                        new BiDashboardWidget(
                                "trend", 612L, 6, 0, 6, 4, 3, 2, null, true, null)),
                List.of(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.STRING,
                                DimensionFilterOperator.EQ, false,
                                new BiScalar(BiScalarType.STRING, "HK")),
                        new BiDashboardFilter(
                                "from", "From", DimensionValueType.DATE,
                                DimensionFilterOperator.GTE, true, null)),
                List.of(
                        new BiDashboardFilterBinding(
                                "region", "sales", 611L, 411L, null),
                        new BiDashboardFilterBinding(
                                "from", "sales", 611L, null, "from")),
                7L, CREATED_AT);
    }

    private static BiVersionAudit draftAudit() {
        return new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L);
    }

    private static BiVersionAudit publishedAudit() {
        return new BiVersionAudit(7L, 8L, CREATED_AT, PUBLISHED_AT, PUBLISHED_AT, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 8L);
    }

    private static BiValidationResult validValidation() {
        return new BiValidationResult(true, DIGEST, List.of(), VALIDATED_AT);
    }
}
