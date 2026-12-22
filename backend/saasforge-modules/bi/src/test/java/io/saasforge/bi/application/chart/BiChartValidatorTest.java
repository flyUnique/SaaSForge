package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.port.BiPublishedQuery;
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
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BiChartValidatorTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00Z");
    private BiChartValidator validator;

    @BeforeEach
    void setUp() {
        validator = new BiChartValidator(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void allEightTypeMatricesAcceptOnlyTheirExactRoles() {
        Fixtures f = fixtures();

        assertValid(chart(BiChartType.KPI, List.of(), List.of(value(f)), null, null,
                style(false)), f);
        assertValid(chart(BiChartType.TABLE, List.of(tableDimension(f)),
                List.of(tableMetric(f)), null, 100, style(true)), f);
        for (BiChartType type : List.of(
                BiChartType.LINE, BiChartType.AREA, BiChartType.BAR,
                BiChartType.STACKED_BAR)) {
            assertValid(chart(type, List.of(category(f)), List.of(value(f)), null, 1000,
                    style(true)), f);
        }
        assertValid(chart(BiChartType.PIE, List.of(category(f)), List.of(value(f)),
                null, 1000, style(true)), f);
        assertValid(chart(BiChartType.DONUT, List.of(category(f)), List.of(value(f)),
                null, 1000, style(true)), f);
    }

    @ParameterizedTest
    @EnumSource(value = BiChartType.class, names = {"LINE", "AREA", "BAR", "STACKED_BAR"})
    void cartesianChartsRequireOneCategoryAndAtLeastOneValueMetric(BiChartType type) {
        Fixtures f = fixtures();
        BiValidationResult noDimension = validator.validate(
                f.chart(), chart(type, List.of(), List.of(value(f)), null, null, style(true)),
                f.dependencies());
        BiValidationResult noMetric = validator.validate(
                f.chart(), chart(type, List.of(category(f)), List.of(), null, null, style(true)),
                f.dependencies());

        assertThat(noDimension.issues()).extracting(BiValidationIssue::code)
                .contains("BI_CHART_BINDING_INVALID");
        assertThat(noMetric.issues()).extracting(BiValidationIssue::code)
                .contains("BI_CHART_BINDING_INVALID");
    }

    @Test
    void kpiPieDonutAndTableRejectIncompatibleRolesAndLimits() {
        Fixtures f = fixtures();
        assertInvalidCode(chart(BiChartType.KPI, List.of(category(f)), List.of(value(f)),
                null, null, style(false)), f, "BI_CHART_BINDING_INVALID");
        assertInvalidCode(chart(BiChartType.PIE, List.of(category(f)),
                List.of(value(f), new BiChartMetricBinding(
                        f.metricVersion().versionId(),
                        BiChartMetricRole.TABLE_COLUMN, 1)), null, null, style(true)), f,
                "BI_CHART_BINDING_INVALID");
        assertInvalidCode(chart(BiChartType.TABLE, List.of(tableDimension(f)),
                List.of(tableMetric(f)), null, 101, style(true)), f,
                "BI_CHART_POINT_LIMIT");
        assertInvalidCode(chart(BiChartType.TABLE, List.of(category(f)),
                List.of(tableMetric(f)), null, null, style(true)), f,
                "BI_CHART_BINDING_INVALID");
    }

    @Test
    void identifierSeriesAndTimeGranularityFollowSemanticCompatibility() {
        Fixtures f = fixtures();
        BiChartDimensionBinding seriesIdentifier = new BiChartDimensionBinding(
                f.identifierVersion().versionId(), BiChartDimensionRole.SERIES, 1, null);
        assertInvalidCode(chart(BiChartType.LINE,
                List.of(category(f), seriesIdentifier), List.of(value(f)), null, null,
                style(true)), f, "BI_CHART_BINDING_INVALID");

        BiChartDimensionBinding timeMissing = new BiChartDimensionBinding(
                f.timeVersion().versionId(), BiChartDimensionRole.CATEGORY, 0, null);
        assertInvalidCode(chart(BiChartType.LINE, List.of(timeMissing), List.of(value(f)),
                null, null, style(true)), f, "BI_CHART_TIME_GRANULARITY_INVALID");

        BiChartDimensionBinding timeUnsupported = new BiChartDimensionBinding(
                f.timeVersion().versionId(), BiChartDimensionRole.CATEGORY, 0,
                TimeGranularity.YEAR);
        assertInvalidCode(chart(BiChartType.LINE, List.of(timeUnsupported), List.of(value(f)),
                null, null, style(true)), f, "BI_CHART_TIME_GRANULARITY_INVALID");

        BiChartDimensionBinding timeDay = new BiChartDimensionBinding(
                f.timeVersion().versionId(), BiChartDimensionRole.CATEGORY, 0,
                TimeGranularity.DAY);
        assertValid(chart(BiChartType.LINE, List.of(timeDay), List.of(value(f)),
                null, null, style(true)), f);
    }

    @Test
    void dependencyClosureMustStayCurrentEnabledSameAppAndDataset() {
        Fixtures f = fixtures();
        BiDimension disabled = stableDimension(
                f.categoryVersion(), DimensionSemanticType.CATEGORY, false, 1L, 20L);
        BiChartDependencies changed = new BiChartDependencies(
                f.dependencies().dataset(), f.dependencies().datasetVersion(),
                List.of(new BiChartDimensionDependency(disabled, f.categoryVersion())),
                f.dependencies().metrics());

        BiValidationResult result = validator.validate(
                f.chart(), chart(BiChartType.BAR, List.of(category(f)), List.of(value(f)),
                        null, null, style(true)), changed);

        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_CHART_DEPENDENCY_CHANGED");
        assertThat(result.issues()).allSatisfy(issue ->
                assertThat(issue.message()).doesNotContain(
                        f.categoryVersion().versionId().toString(), "region"));
    }

    @Test
    void sortStyleDigestAndPointLimitsAccumulateBoundedIssues() {
        Fixtures f = fixtures();
        BiChartSort missing = new BiChartSort(
                BiChartSortTarget.METRIC, 9, BiSortDirection.ASC, BiNullOrder.FIRST);
        BiChartVersion chart = chart(BiChartType.TABLE, List.of(tableDimension(f)),
                List.of(tableMetric(f)), missing, 101, style(true));
        BiChartVersion drifted = new BiChartVersion(
                chart.versionId(), chart.appId(), chart.chartId(), chart.revisionNo(),
                chart.status(), chart.datasetVersionId(), chart.chartType(),
                chart.dimensionBindings(), chart.metricBindings(), chart.sort(), chart.topN(),
                chart.style(), "f".repeat(64), null, chart.audit(), chart.versionNo());

        BiValidationResult result = validator.validate(f.chart(), drifted, f.dependencies());

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting(BiValidationIssue::code)
                .contains("BI_CHART_SORT_INVALID", "BI_CHART_POINT_LIMIT",
                        "BI_CHART_DIGEST_INVALID");
        assertThat(result.issues()).hasSizeLessThanOrEqualTo(100);
    }

    private void assertValid(BiChartVersion chart, Fixtures f) {
        assertThat(validator.validate(f.chart(), chart, f.dependencies()).valid()).isTrue();
    }

    private void assertInvalidCode(
            BiChartVersion chart, Fixtures f, String code
    ) {
        assertThat(validator.validate(f.chart(), chart, f.dependencies()).issues())
                .extracting(BiValidationIssue::code).contains(code);
    }

    private static BiChartVersion chart(
            BiChartType type,
            List<BiChartDimensionBinding> dimensions,
            List<BiChartMetricBinding> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) {
        return BiChartVersion.draft(
                500L, 1L, 50L, 1, 200L, type, dimensions, metrics,
                sort, topN, style, 9L, NOW.minusSeconds(10));
    }

    private static BiChartDimensionBinding category(Fixtures f) {
        return new BiChartDimensionBinding(
                f.categoryVersion().versionId(), BiChartDimensionRole.CATEGORY, 0, null);
    }

    private static BiChartDimensionBinding tableDimension(Fixtures f) {
        return new BiChartDimensionBinding(
                f.identifierVersion().versionId(), BiChartDimensionRole.TABLE_COLUMN, 0, null);
    }

    private static BiChartMetricBinding value(Fixtures f) {
        return value(f, 0);
    }

    private static BiChartMetricBinding value(Fixtures f, int order) {
        return new BiChartMetricBinding(
                f.metricVersion().versionId(), BiChartMetricRole.VALUE, order);
    }

    private static BiChartMetricBinding tableMetric(Fixtures f) {
        return new BiChartMetricBinding(
                f.metricVersion().versionId(), BiChartMetricRole.TABLE_COLUMN, 0);
    }

    private static BiChartStyle style(boolean legend) {
        return new BiChartStyle(legend, true, false, List.of("#112233"), 2);
    }

    private static Fixtures fixtures() {
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset dataset = new BiDataset(
                20L, 1L, "DATA", "Data", null, datasetVersion.versionId(), true,
                9L, 9L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
        BiDimensionVersion category = publishedDimension(
                301L, 31L, DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null);
        BiDimensionVersion identifier = publishedDimension(
                302L, 32L, DimensionValueType.STRING, DimensionSemanticType.IDENTIFIER,
                List.of(), null);
        BiDimensionVersion time = publishedDimension(
                303L, 33L, DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY, TimeGranularity.MONTH), "Asia/Hong_Kong");
        BiMetricVersion metric = publishedMetric(401L, 41L);
        BiChartDependencies dependencies = new BiChartDependencies(
                dataset, datasetVersion,
                List.of(
                        new BiChartDimensionDependency(
                                stableDimension(category, DimensionSemanticType.CATEGORY,
                                        true, 1L, 20L), category),
                        new BiChartDimensionDependency(
                                stableDimension(identifier, DimensionSemanticType.IDENTIFIER,
                                        true, 1L, 20L), identifier),
                        new BiChartDimensionDependency(
                                stableDimension(time, DimensionSemanticType.TIME,
                                        true, 1L, 20L), time)),
                List.of(new BiChartMetricDependency(
                        new BiMetric(41L, 1L, 20L, "TOTAL", "Total", null,
                                metric.versionId(), true, 9L, 9L,
                                NOW.minusSeconds(100), NOW.minusSeconds(100), 0L), metric)));
        BiChart stable = BiChart.create(
                50L, 1L, "CHART", "Chart", null, 9L, NOW.minusSeconds(100));
        return new Fixtures(stable, dependencies, category, identifier, time, metric);
    }

    private static BiDimension stableDimension(
            BiDimensionVersion version,
            DimensionSemanticType ignored,
            boolean enabled,
            Long appId,
            Long datasetId
    ) {
        return new BiDimension(
                version.dimensionId(), appId, datasetId, "D" + version.dimensionId(),
                "Dimension " + version.dimensionId(), null,
                version.versionId(), enabled, 9L, 9L,
                NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
    }

    private static BiDimensionVersion publishedDimension(
            Long versionId,
            Long dimensionId,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> granularities,
            String zone
    ) {
        BiDimensionVersion draft = BiDimensionVersion.draft(
                versionId, 1L, dimensionId, 1, 20L, 200L,
                semanticType == DimensionSemanticType.TIME ? "occurred_at" : "region",
                valueType, semanticType, granularities, zone, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IS_NULL),
                "(none)", null, "ASC", 9L, NOW.minusSeconds(90));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(80)), 7L, NOW.minusSeconds(80)).publish(9L, NOW.minusSeconds(70));
    }

    private static BiMetricVersion publishedMetric(Long versionId, Long metricId) {
        BiMetricVersion draft = BiMetricVersion.draft(
                versionId, 1L, metricId, 1, 20L, 200L, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null,
                MetricEmptyValuePolicy.ZERO, 9L, NOW.minusSeconds(90));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(80)), 7L, NOW.minusSeconds(80)).publish(9L, NOW.minusSeconds(70));
    }

    private static BiDatasetVersion publishedDataset() {
        BiPublishedQuery query = new BiPublishedQuery(70L, "chart_test", 71L, 1, "a".repeat(64), 72L, 73L, "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},"
                        + "{\"name\":\"occurred_at\",\"type\":\"datetime\"},"
                        + "{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query, List.of(), 1000, 10, 180,
                9L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(9L, NOW.minusSeconds(80));
    }

    private record Fixtures(
            BiChart chart,
            BiChartDependencies dependencies,
            BiDimensionVersion categoryVersion,
            BiDimensionVersion identifierVersion,
            BiDimensionVersion timeVersion,
            BiMetricVersion metricVersion
    ) {
    }
}
