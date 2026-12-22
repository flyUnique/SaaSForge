package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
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
import io.saasforge.bi.domain.version.BiValidationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiResultShaperTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00Z");
    private BiResultShaper shaper;

    @BeforeEach
    void setUp() {
        shaper = new BiResultShaper();
    }

    @Test
    void countCountsNonNullCountRowsCountsAllAndDistinctUsesTypedIdentity() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.KPI, List.of(), List.of(
                        metric(f.count(), 0), metric(f.countRows(), 1),
                        metric(f.countDistinct(), 2)), null, null));

        BiChartData data = shaper.shape(chart, f.dependencies(), result(List.of(
                row("HK", 1L, "1.0", null, "2026-01-01", "2026-01-01T00:00:00Z"),
                row("HK", 1L, "2.0", "x", "2026-01-02", "2026-01-02T00:00:00Z"),
                row("SG", 2L, "3.0", "x", "2026-01-03", "2026-01-03T00:00:00Z"))),
                List.of());

        assertThat(data.metric("COUNT")).isEqualByComparingTo("2");
        assertThat(data.metric("ROWS")).isEqualByComparingTo("3");
        assertThat(data.metric("DISTINCT")).isEqualByComparingTo("1");
        assertThat(data.columns()).isEmpty();
        assertThat(data.rows()).isEmpty();
    }

    @Test
    void allSixFiltersAreTypedAndRunBeforeGrouping() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(
                        category(f.region()),
                        new BiChartDimensionBinding(
                                f.quantity().versionId(),
                                BiChartDimensionRole.TABLE_COLUMN, 1, null),
                        new BiChartDimensionBinding(
                                f.note().versionId(),
                                BiChartDimensionRole.TABLE_COLUMN, 2, null)),
                List.of(metric(f.sum(), 0)),
                null, null));
        List<BiDatasetRow> rows = List.of(
                row("HK", 1L, "10.5", "a", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("HK", 2L, "20.5", "b", "2026-01-02", "2026-01-02T00:00:00Z"),
                row("SG", 3L, "30.5", null, "2026-01-03", "2026-01-03T00:00:00Z"));

        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.region(), DimensionFilterOperator.IN,
                        string("HK")))).categories()).containsExactly("HK");
        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.quantity(), DimensionFilterOperator.BETWEEN,
                        integer(2), integer(3)))).categories()).containsExactly("HK", "SG");
        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.quantity(), DimensionFilterOperator.GTE,
                        integer(3)))).categories()).containsExactly("SG");
        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.quantity(), DimensionFilterOperator.LTE,
                        integer(1)))).categories()).containsExactly("HK");
        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.region(), DimensionFilterOperator.EQ,
                        string("SG")))).categories()).containsExactly("SG");
        assertThat(shaper.shape(chart, f.dependencies(), result(rows), List.of(
                filter(f.note(), DimensionFilterOperator.IS_NULL))).categories())
                .containsExactly("SG");
    }

    @Test
    void filterBoundaryRejectsUnknownDuplicateWrongCarrierAndInvertedRangeBeforeScanning() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.region())), List.of(metric(f.sum(), 0)),
                null, null));
        BiDatasetQueryResult poisonous = new BiDatasetQueryResult(
                columns(), List.of(row("HK", 1L, "1", "a", "2026-01-01",
                        "2026-01-01T00:00:00Z")), NOW);

        assertThatThrownBy(() -> shaper.shape(chart, f.dependencies(), poisonous,
                List.of(new BiDimensionFilter(999L, DimensionFilterOperator.EQ,
                        List.of(string("HK"))))))
                .isInstanceOf(BiChartResultException.class)
                .hasMessage("Chart filter is invalid");
        assertThatThrownBy(() -> shaper.shape(chart, f.dependencies(), poisonous,
                List.of(filter(f.region(), DimensionFilterOperator.EQ, string("HK")),
                        filter(f.region(), DimensionFilterOperator.EQ, string("SG")))))
                .isInstanceOf(BiChartResultException.class);
        assertThatThrownBy(() -> shaper.shape(chart, f.dependencies(), poisonous,
                List.of(filter(f.quantity(), DimensionFilterOperator.EQ,
                        new BiScalar(BiScalarType.DECIMAL, BigDecimal.ONE)))))
                .isInstanceOf(BiChartResultException.class);
        assertThatThrownBy(() -> shaper.shape(chart, f.dependencies(), poisonous,
                List.of(filter(f.quantity(), DimensionFilterOperator.BETWEEN,
                        integer(3), integer(2)))))
                .isInstanceOf(BiChartResultException.class);
    }

    @Test
    void numericAggregationsUseBigDecimalAndExplicitEmptyPolicies() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.KPI, List.of(), List.of(
                        metric(f.sum(), 0), metric(f.avg(), 1), metric(f.min(), 2),
                        metric(f.max(), 3)), null, null));

        BiChartData data = shaper.shape(chart, f.dependencies(), result(List.of(
                row("HK", 1L, "0.1", "a", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("HK", 2L, "0.2", "b", "2026-01-02", "2026-01-02T00:00:00Z"))),
                List.of());

        assertThat(data.metric("SUM")).isEqualByComparingTo("0.3");
        assertThat(data.metric("AVG")).isEqualByComparingTo("0.15");
        assertThat(data.metric("MIN")).isEqualByComparingTo("0.1");
        assertThat(data.metric("MAX")).isEqualByComparingTo("0.2");

        BiChartData empty = shaper.shape(chart, f.dependencies(), result(List.of()), List.of());
        assertThat(empty.metric("SUM")).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(empty.metrics()).containsEntry("AVG", null)
                .containsEntry("MIN", null).containsEntry("MAX", null);
    }

    @Test
    void groupingSortTopNNullsAndInputPermutationAreDeterministic() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.region())), List.of(metric(f.sum(), 0)),
                new BiChartSort(BiChartSortTarget.METRIC, 0,
                        BiSortDirection.DESC, BiNullOrder.LAST), 2));
        List<BiDatasetRow> source = new ArrayList<>(List.of(
                row("B", 1L, "10", "a", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("A", 2L, "10", "b", "2026-01-02", "2026-01-02T00:00:00Z"),
                row(null, 3L, "20", "c", "2026-01-03", "2026-01-03T00:00:00Z")));
        BiChartData first = shaper.shape(chart, f.dependencies(), result(source), List.of());
        Collections.reverse(source);
        BiChartData second = shaper.shape(chart, f.dependencies(), result(source), List.of());

        assertThat(first).isEqualTo(second);
        assertThat(first.categories()).containsExactly("(none)", "A");
    }

    @Test
    void decimalGroupingFilteringAndDistinctShareOneCanonicalTypedIdentity() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.amount())),
                List.of(metric(f.sum(), 0), metric(f.decimalDistinct(), 1)), null, null));
        List<BiDatasetRow> source = new ArrayList<>(List.of(
                row("HK", 1L, "1.0", "a", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("SG", 2L, "1.00", "b", "2026-01-02", "2026-01-02T00:00:00Z"),
                row("US", 3L, "-0.00", "c", "2026-01-03", "2026-01-03T00:00:00Z"),
                row("AU", 4L, "0.0", "d", "2026-01-04", "2026-01-04T00:00:00Z")));
        BiDimensionFilter equalOne = filter(
                f.amount(), DimensionFilterOperator.EQ, decimal("1.000"));

        BiChartData all = shaper.shape(chart, f.dependencies(), result(source), List.of());
        BiChartData first = shaper.shape(
                chart, f.dependencies(), result(source), List.of(equalOne));
        Collections.reverse(source);
        BiChartData reversedAll = shaper.shape(
                chart, f.dependencies(), result(source), List.of());
        BiChartData second = shaper.shape(
                chart, f.dependencies(), result(source), List.of(equalOne));

        assertThat(all).isEqualTo(reversedAll);
        assertThat(all.categories()).containsExactly("0", "1");
        assertThat(all.series()).extracting(BiChartSeries::values)
                .containsExactly(
                        List.of(new BigDecimal("0.00"), new BigDecimal("2.00")),
                        List.of(BigDecimal.ONE, BigDecimal.ONE));
        assertThat(first).isEqualTo(second);
        assertThat(first.categories()).containsExactly("1");
        assertThat(first.series()).extracting(series -> series.values().getFirst())
                .containsExactly(new BigDecimal("2.00"), BigDecimal.ONE);
    }

    @Test
    void millionScaleDecimalCategoryUsesCompactCanonicalScientificLabel() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.amount())),
                List.of(metric(f.sum(), 0)), null, null));

        BiChartData data = shaper.shape(chart, f.dependencies(), result(List.of(
                row("HK", 1L, "1e1000000", "a", "2026-01-01",
                        "2026-01-01T00:00:00Z"))), List.of());

        assertThat(data.categories()).extracting(String::length)
                .allMatch(length -> length <= 16);
        assertThat(data.categories()).containsExactly("1E+1000000");
    }

    @Test
    void largePositiveAndNegativeExponentLabelsStayBoundedAndPermutationStable() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.amount())),
                List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> rows = new ArrayList<>(List.of(
                row("A", 1L, "1e1000000", "a", "2026-01-01",
                        "2026-01-01T00:00:00Z"),
                row("B", 2L, "-1e1000000", "b", "2026-01-02",
                        "2026-01-02T00:00:00Z"),
                row("C", 3L, "1e-1000000", "c", "2026-01-03",
                        "2026-01-03T00:00:00Z"),
                row("D", 4L, "-1e-1000000", "d", "2026-01-04",
                        "2026-01-04T00:00:00Z")));

        BiChartData first = shaper.shape(
                chart, f.dependencies(), result(rows), List.of());
        Collections.reverse(rows);
        BiChartData second = shaper.shape(
                chart, f.dependencies(), result(rows), List.of());

        assertThat(first.categories()).extracting(String::length)
                .allMatch(length -> length <= 16);
        assertThat(first.categories()).containsExactly(
                "-1E+1000000", "-1E-1000000", "1E+1000000", "1E-1000000");
        assertThat(first.categories().stream().mapToInt(String::length).sum())
                .isLessThanOrEqualTo(64);
        assertThat(first).isEqualTo(second);
    }

    @Test
    void oversizedDecimalCoefficientFailsWithBoundedNonSensitiveError() {
        Fixtures f = fixtures();
        BiChartVersion chart = validated(chart(
                BiChartType.BAR, List.of(category(f.amount())),
                List.of(metric(f.sum(), 0)), null, null));
        String oversized = "9".repeat(4_097);

        assertThatThrownBy(() -> shaper.shape(
                chart, f.dependencies(), result(List.of(
                        row("HK", 1L, oversized, "a", "2026-01-01",
                                "2026-01-01T00:00:00Z"))), List.of()))
                .isInstanceOfSatisfying(BiChartResultException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_CHART_RESULT_INVALID");
                    assertThat(error).hasMessage("Chart source data is invalid");
                    assertThat(error.getMessage()).doesNotContain(oversized);
                });
    }

    @Test
    void nullAndRealLabelCollisionsKeepDistinctCategoryAndSeriesIdentity() {
        Fixtures f = fixtures();
        BiChartVersion categories = validated(chart(
                BiChartType.BAR, List.of(category(f.region())),
                List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> categoryRows = new ArrayList<>(List.of(
                row(null, 1L, "1", "a", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("(none)", 2L, "2", "b", "2026-01-02", "2026-01-02T00:00:00Z")));
        BiChartData firstCategories = shaper.shape(
                categories, f.dependencies(), result(categoryRows), List.of());
        Collections.reverse(categoryRows);
        BiChartData secondCategories = shaper.shape(
                categories, f.dependencies(), result(categoryRows), List.of());

        assertThat(firstCategories).isEqualTo(secondCategories);
        assertThat(firstCategories.categories()).containsExactly("(none)", "(none)");
        assertThat(firstCategories.series().getFirst().values())
                .containsExactly(BigDecimal.ONE, new BigDecimal("2"));

        BiChartVersion series = validated(chart(
                BiChartType.BAR,
                List.of(category(f.region()), new BiChartDimensionBinding(
                        f.note().versionId(), BiChartDimensionRole.SERIES, 1, null)),
                List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> seriesRows = new ArrayList<>(List.of(
                row("A", 1L, "1", null, "2026-01-01", "2026-01-01T00:00:00Z"),
                row("A", 2L, "2", "(none)", "2026-01-02", "2026-01-02T00:00:00Z")));
        BiChartData firstSeries = shaper.shape(
                series, f.dependencies(), result(seriesRows), List.of());
        Collections.reverse(seriesRows);
        BiChartData secondSeries = shaper.shape(
                series, f.dependencies(), result(seriesRows), List.of());

        assertThat(firstSeries).isEqualTo(secondSeries);
        assertThat(firstSeries.series()).hasSize(2);
        assertThat(firstSeries.series()).extracting(BiChartSeries::key)
                .doesNotHaveDuplicates();
        assertThat(firstSeries.series()).extracting(BiChartSeries::name)
                .containsExactly("SUM / (none)", "SUM / (none)");
        assertThat(firstSeries.series()).extracting(item -> item.values().getFirst())
                .containsExactly(BigDecimal.ONE, new BigDecimal("2"));
    }

    @Test
    void descendingSortKeepsExplicitNullOrderAndPublishedSnapshotsAreReplayable() {
        Fixtures f = fixtures();
        BiChartVersion sorted = validated(chart(
                BiChartType.BAR, List.of(category(f.region())), List.of(metric(f.avg(), 0)),
                new BiChartSort(BiChartSortTarget.METRIC, 0,
                        BiSortDirection.DESC, BiNullOrder.LAST), null));

        BiChartData data = shaper.shape(sorted, f.dependencies(), result(List.of(
                row("B", 1L, null, "b", "2026-01-01", "2026-01-01T00:00:00Z"),
                row("A", 2L, "10", "a", "2026-01-02", "2026-01-02T00:00:00Z"))),
                List.of());
        assertThat(data.categories()).containsExactly("A", "B");

        BiChartVersion published = validated(chart(
                BiChartType.KPI, List.of(), List.of(metric(f.sum(), 0)), null, null))
                .publish(9L, NOW.plusSeconds(1));
        BiChartVersion archived = published.archive(7L, NOW.plusSeconds(2));
        assertThat(shaper.shape(published, f.dependencies(), result(List.of()), List.of())
                .metric("SUM")).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(shaper.shape(archived, f.dependencies(), result(List.of()), List.of())
                .metric("SUM")).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void dateAndDatetimeUseFrozenTemporalBucketing() {
        Fixtures f = fixtures();
        BiChartVersion date = validated(chart(BiChartType.LINE,
                List.of(new BiChartDimensionBinding(
                        f.date().versionId(), BiChartDimensionRole.CATEGORY, 0,
                        TimeGranularity.MONTH)), List.of(metric(f.sum(), 0)), null, null));
        BiChartVersion datetime = validated(chart(BiChartType.LINE,
                List.of(new BiChartDimensionBinding(
                        f.instant().versionId(), BiChartDimensionRole.CATEGORY, 0,
                        TimeGranularity.DAY)), List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> rows = List.of(
                row("HK", 1L, "1", "a", "2026-01-31", "2026-01-31T16:30:00Z"),
                row("HK", 1L, "2", "b", "2026-02-01", "2026-02-01T01:00:00Z"));

        assertThat(shaper.shape(date, f.dependencies(), result(rows), List.of()).categories())
                .containsExactly("2026-01-01", "2026-02-01");
        assertThat(shaper.shape(datetime, f.dependencies(), result(rows), List.of()).categories())
                .containsExactly("2026-02-01");
    }

    @Test
    void tableProjectsOnlyDeclaredColumnsAndAllShapesAreDeeplyImmutable() {
        Fixtures f = fixtures();
        BiChartVersion table = validated(chart(BiChartType.TABLE,
                List.of(new BiChartDimensionBinding(
                        f.region().versionId(), BiChartDimensionRole.TABLE_COLUMN, 0, null)),
                List.of(new BiChartMetricBinding(
                        f.sum().versionId(), BiChartMetricRole.TABLE_COLUMN, 0)), null, 100));
        BiChartData data = shaper.shape(table, f.dependencies(), result(List.of(
                row("HK", 1L, "10.5", "secret", "2026-01-01",
                        "2026-01-01T00:00:00Z"))), List.of());

        assertThat(data.columns()).extracting(BiChartColumn::key)
                .containsExactly("REGION", "SUM");
        assertThat(data.rows()).singleElement().satisfies(row ->
                assertThat(row).containsOnlyKeys("REGION", "SUM"));
        assertThatThrownBy(() -> data.categories().add("bad"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> data.rows().getFirst().put("bad", string("x")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void hardBoundsAndRowSchemaMismatchFailRatherThanTruncate() {
        Fixtures f = fixtures();
        LinkedHashMap<String, BiScalar> wrongCarrier = new LinkedHashMap<>(row(
                "HK", 1L, "1", "note", "2026-01-01",
                "2026-01-01T00:00:00Z").values());
        wrongCarrier.put("note", integer(7));
        BiChartVersion count = validated(chart(
                BiChartType.KPI, List.of(), List.of(metric(f.count(), 0)), null, null));
        assertThatThrownBy(() -> shaper.shape(count, f.dependencies(),
                result(List.of(new BiDatasetRow(wrongCarrier))), List.of()))
                .isInstanceOf(BiChartResultException.class)
                .hasMessage("Chart source data is invalid");

        BiChartVersion table = validated(chart(BiChartType.TABLE,
                List.of(new BiChartDimensionBinding(
                        f.region().versionId(), BiChartDimensionRole.TABLE_COLUMN, 0, null)),
                List.of(), null, null));
        List<BiDatasetRow> rows101 = new ArrayList<>();
        for (int index = 0; index < 101; index++) {
            rows101.add(row("R" + index, (long) index, "1", null,
                    "2026-01-01", "2026-01-01T00:00:00Z"));
        }
        assertThatThrownBy(() -> shaper.shape(
                table, f.dependencies(), result(rows101), List.of()))
                .isInstanceOf(BiChartResultException.class)
                .hasMessage("Chart result exceeds the point limit");

        BiChartVersion grouped = validated(chart(BiChartType.BAR,
                List.of(category(f.region())), List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> rows1001 = new ArrayList<>();
        for (int index = 0; index < 1001; index++) {
            rows1001.add(row("R" + index, (long) index, "1", null,
                    "2026-01-01", "2026-01-01T00:00:00Z"));
        }
        assertThatThrownBy(() -> shaper.shape(
                grouped, f.dependencies(), result(rows1001), List.of()))
                .isInstanceOf(BiChartResultException.class);
    }

    @Test
    void groupedLimitCountsEmittedMatrixCellsAfterSortAndTopN() {
        Fixtures f = fixtures();
        BiChartVersion grouped = validated(chart(BiChartType.BAR,
                List.of(category(f.region()), new BiChartDimensionBinding(
                        f.note().versionId(), BiChartDimensionRole.SERIES, 1, null)),
                List.of(metric(f.sum(), 0)), null, null));
        List<BiDatasetRow> exactlyOneThousand = matrixRows(500, true);
        BiChartData exact = shaper.shape(
                grouped, f.dependencies(), result(exactlyOneThousand), List.of());
        assertThat(exact.categories()).hasSize(500);
        assertThat(exact.series()).hasSize(2);

        assertThatThrownBy(() -> shaper.shape(
                grouped, f.dependencies(), result(matrixRows(501, true)), List.of()))
                .isInstanceOf(BiChartResultException.class)
                .hasMessage("Chart result exceeds the point limit");

        List<BiDatasetRow> sparse = matrixRows(501, false);
        assertThatThrownBy(() -> shaper.shape(
                grouped, f.dependencies(), result(sparse), List.of()))
                .isInstanceOf(BiChartResultException.class)
                .hasMessage("Chart result exceeds the point limit");

        BiChartVersion limited = validated(chart(BiChartType.BAR,
                grouped.dimensionBindings(), grouped.metricBindings(), null, 500));
        BiChartData afterTopN = shaper.shape(
                limited, f.dependencies(), result(sparse), List.of());
        assertThat(afterTopN.categories()).hasSize(500);
        assertThat(afterTopN.series()).hasSize(2);
    }

    @Test
    void tableKeepsItsIndependentHundredRowLimitEvenAboveOneThousandCells() {
        Fixtures f = fixtures();
        BiChartVersion table = validated(chart(BiChartType.TABLE,
                List.of(
                        tableDimension(f.region(), 0), tableDimension(f.quantity(), 1),
                        tableDimension(f.note(), 2), tableDimension(f.date(), 3),
                        tableDimension(f.instant(), 4)),
                List.of(
                        tableMetric(f.count(), 0), tableMetric(f.countRows(), 1),
                        tableMetric(f.countDistinct(), 2), tableMetric(f.sum(), 3),
                        tableMetric(f.avg(), 4), tableMetric(f.min(), 5),
                        tableMetric(f.max(), 6), tableMetric(f.decimalDistinct(), 7)),
                null, 100));
        List<BiDatasetRow> rows = new ArrayList<>();
        for (int index = 0; index < 100; index++) {
            rows.add(row("R" + index, (long) index, "1", "N" + index,
                    "2026-01-01", "2026-01-01T00:00:00Z"));
        }

        BiChartData data = shaper.shape(table, f.dependencies(), result(rows), List.of());

        assertThat(data.rows()).hasSize(100);
        assertThat(data.columns()).hasSize(13);
    }

    private static BiChartVersion validated(BiChartVersion draft) {
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
    }

    private static BiChartVersion chart(
            BiChartType type,
            List<BiChartDimensionBinding> dimensions,
            List<BiChartMetricBinding> metrics,
            BiChartSort sort,
            Integer topN
    ) {
        return BiChartVersion.draft(
                500L, 1L, 50L, 1, 200L, type, dimensions, metrics, sort, topN,
                new BiChartStyle(type != BiChartType.KPI, true, false, List.of(), null),
                9L, NOW.minusSeconds(1));
    }

    private static BiChartDimensionBinding category(BiDimensionVersion dimension) {
        return new BiChartDimensionBinding(
                dimension.versionId(), BiChartDimensionRole.CATEGORY, 0, null);
    }

    private static BiChartDimensionBinding tableDimension(
            BiDimensionVersion dimension,
            int order
    ) {
        return new BiChartDimensionBinding(
                dimension.versionId(), BiChartDimensionRole.TABLE_COLUMN, order, null);
    }

    private static BiChartMetricBinding metric(BiMetricVersion metric, int order) {
        return new BiChartMetricBinding(metric.versionId(), BiChartMetricRole.VALUE, order);
    }

    private static BiChartMetricBinding tableMetric(BiMetricVersion metric, int order) {
        return new BiChartMetricBinding(
                metric.versionId(), BiChartMetricRole.TABLE_COLUMN, order);
    }

    private static BiDimensionFilter filter(
            BiDimensionVersion dimension,
            DimensionFilterOperator operator,
            BiScalar... values
    ) {
        return new BiDimensionFilter(dimension.versionId(), operator, List.of(values));
    }

    private static BiScalar string(String value) {
        return new BiScalar(BiScalarType.STRING, value);
    }

    private static BiScalar integer(long value) {
        return new BiScalar(BiScalarType.INTEGER, value);
    }

    private static BiScalar decimal(String value) {
        return new BiScalar(BiScalarType.DECIMAL, new BigDecimal(value));
    }

    private static List<BiDatasetRow> matrixRows(int categories, boolean dense) {
        List<BiDatasetRow> rows = new ArrayList<>();
        for (int index = 0; index < categories; index++) {
            rows.add(row("R" + index, (long) index, "1",
                    index % 2 == 0 ? "A" : "B", "2026-01-01",
                    "2026-01-01T00:00:00Z"));
            if (dense) {
                rows.add(row("R" + index, (long) index, "1",
                        index % 2 == 0 ? "B" : "A", "2026-01-01",
                        "2026-01-01T00:00:00Z"));
            }
        }
        return rows;
    }

    private static BiDatasetQueryResult result(List<BiDatasetRow> rows) {
        return new BiDatasetQueryResult(columns(), rows, NOW);
    }

    private static List<String> columns() {
        return List.of("region", "quantity", "amount", "note", "business_date", "occurred_at");
    }

    private static BiDatasetRow row(
            String region,
            Long quantity,
            String amount,
            String note,
            String businessDate,
            String occurredAt
    ) {
        LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
        values.put("region", region == null
                ? new BiScalar(BiScalarType.NULL, null) : string(region));
        values.put("quantity", quantity == null
                ? new BiScalar(BiScalarType.NULL, null) : integer(quantity));
        values.put("amount", amount == null
                ? new BiScalar(BiScalarType.NULL, null)
                : new BiScalar(BiScalarType.DECIMAL, new BigDecimal(amount)));
        values.put("note", note == null
                ? new BiScalar(BiScalarType.NULL, null) : string(note));
        values.put("business_date", businessDate == null
                ? new BiScalar(BiScalarType.NULL, null)
                : new BiScalar(BiScalarType.DATE, LocalDate.parse(businessDate)));
        values.put("occurred_at", occurredAt == null
                ? new BiScalar(BiScalarType.NULL, null)
                : new BiScalar(BiScalarType.INSTANT, Instant.parse(occurredAt)));
        return new BiDatasetRow(values);
    }

    private static Fixtures fixtures() {
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset dataset = new BiDataset(
                20L, 1L, "DATA", "Data", null, 200L, true, 9L, 9L,
                NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
        BiDimensionVersion region = dimension(
                301L, 31L, "region", DimensionValueType.STRING,
                DimensionSemanticType.CATEGORY, List.of(), null,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN,
                        DimensionFilterOperator.IS_NULL));
        BiDimensionVersion quantity = dimension(
                302L, 32L, "quantity", DimensionValueType.INTEGER,
                DimensionSemanticType.CATEGORY, List.of(), null,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN,
                        DimensionFilterOperator.BETWEEN, DimensionFilterOperator.GTE,
                        DimensionFilterOperator.LTE, DimensionFilterOperator.IS_NULL));
        BiDimensionVersion note = dimension(
                303L, 33L, "note", DimensionValueType.STRING,
                DimensionSemanticType.CATEGORY, List.of(), null,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN,
                        DimensionFilterOperator.IS_NULL));
        BiDimensionVersion date = dimension(
                304L, 34L, "business_date", DimensionValueType.DATE,
                DimensionSemanticType.TIME, List.of(TimeGranularity.DAY, TimeGranularity.MONTH),
                null, List.of(DimensionFilterOperator.EQ));
        BiDimensionVersion instant = dimension(
                305L, 35L, "occurred_at", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME, List.of(TimeGranularity.DAY, TimeGranularity.MONTH),
                "Asia/Hong_Kong", List.of(DimensionFilterOperator.EQ));
        BiDimensionVersion amount = dimension(
                306L, 36L, "amount", DimensionValueType.DECIMAL,
                DimensionSemanticType.CATEGORY, List.of(), null,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN,
                        DimensionFilterOperator.BETWEEN, DimensionFilterOperator.GTE,
                        DimensionFilterOperator.LTE));
        List<BiMetricVersion> metrics = List.of(
                metric(401L, 41L, "COUNT", "note", MetricAggregation.COUNT,
                        DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO),
                metric(402L, 42L, "ROWS", null, MetricAggregation.COUNT_ROWS,
                        DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO),
                metric(403L, 43L, "DISTINCT", "note", MetricAggregation.COUNT_DISTINCT,
                        DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO),
                metric(404L, 44L, "SUM", "amount", MetricAggregation.SUM,
                        DimensionValueType.DECIMAL, MetricEmptyValuePolicy.ZERO),
                metric(405L, 45L, "AVG", "amount", MetricAggregation.AVG,
                        DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL),
                metric(406L, 46L, "MIN", "amount", MetricAggregation.MIN,
                        DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL),
                metric(407L, 47L, "MAX", "amount", MetricAggregation.MAX,
                        DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL),
                metric(408L, 48L, "DECIMAL_DISTINCT", "amount",
                        MetricAggregation.COUNT_DISTINCT,
                        DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO));
        List<BiChartDimensionDependency> dimensionDependencies = List.of(
                dependency(region, "REGION", "Region"), dependency(quantity, "QUANTITY", "Quantity"),
                dependency(note, "NOTE", "Note"), dependency(date, "DATE", "Date"),
                dependency(instant, "INSTANT", "Instant"),
                dependency(amount, "AMOUNT", "Amount"));
        List<BiChartMetricDependency> metricDependencies = new ArrayList<>();
        for (int index = 0; index < metrics.size(); index++) {
            BiMetricVersion version = metrics.get(index);
            String code = List.of(
                    "COUNT", "ROWS", "DISTINCT", "SUM", "AVG", "MIN", "MAX",
                    "DECIMAL_DISTINCT")
                    .get(index);
            metricDependencies.add(new BiChartMetricDependency(
                    new BiMetric(version.metricId(), 1L, 20L, code, code, null,
                            version.versionId(), true, 9L, 9L,
                            NOW.minusSeconds(100), NOW.minusSeconds(100), 0L), version));
        }
        BiChartDependencies dependencies = new BiChartDependencies(
                dataset, datasetVersion, dimensionDependencies, metricDependencies);
        return new Fixtures(dependencies, region, quantity, note, date, instant, amount,
                metrics.get(0), metrics.get(1), metrics.get(2), metrics.get(3),
                metrics.get(4), metrics.get(5), metrics.get(6), metrics.get(7));
    }

    private static BiChartDimensionDependency dependency(
            BiDimensionVersion version, String code, String name
    ) {
        return new BiChartDimensionDependency(
                new BiDimension(version.dimensionId(), 1L, 20L, code, name, null,
                        version.versionId(), true, 9L, 9L,
                        NOW.minusSeconds(100), NOW.minusSeconds(100), 0L), version);
    }

    private static BiDimensionVersion dimension(
            Long versionId,
            Long stableId,
            String source,
            DimensionValueType type,
            DimensionSemanticType semantic,
            List<TimeGranularity> granularities,
            String zone,
            List<DimensionFilterOperator> operators
    ) {
        BiDimensionVersion draft = BiDimensionVersion.draft(
                versionId, 1L, stableId, 1, 20L, 200L, source, type, semantic,
                granularities, zone, TemporalSemantics.ISO_V1, operators,
                "(none)", null, "ASC", 9L, NOW.minusSeconds(90));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(80)), 7L, NOW.minusSeconds(80)).publish(9L, NOW.minusSeconds(70));
    }

    private static BiMetricVersion metric(
            Long versionId,
            Long stableId,
            String ignoredCode,
            String source,
            MetricAggregation aggregation,
            DimensionValueType type,
            MetricEmptyValuePolicy emptyPolicy
    ) {
        BiMetricVersion draft = BiMetricVersion.draft(
                versionId, 1L, stableId, 1, 20L, 200L, source, aggregation, type,
                null, null, emptyPolicy, 9L, NOW.minusSeconds(90));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(80)), 7L, NOW.minusSeconds(80)).publish(9L, NOW.minusSeconds(70));
    }

    private static BiDatasetVersion publishedDataset() {
        BiPublishedQuery query = new BiPublishedQuery(70L, "shaper_test", 71L, 1, "a".repeat(64), 72L, 73L, "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},"
                        + "{\"name\":\"quantity\",\"type\":\"integer\"},"
                        + "{\"name\":\"amount\",\"type\":\"decimal\"},"
                        + "{\"name\":\"note\",\"type\":\"string\"},"
                        + "{\"name\":\"business_date\",\"type\":\"date\"},"
                        + "{\"name\":\"occurred_at\",\"type\":\"datetime\"}]", 10000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query, List.of(), 10000, 10, 180,
                9L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(9L, NOW.minusSeconds(80));
    }

    private record Fixtures(
            BiChartDependencies dependencies,
            BiDimensionVersion region,
            BiDimensionVersion quantity,
            BiDimensionVersion note,
            BiDimensionVersion date,
            BiDimensionVersion instant,
            BiDimensionVersion amount,
            BiMetricVersion count,
            BiMetricVersion countRows,
            BiMetricVersion countDistinct,
            BiMetricVersion sum,
            BiMetricVersion avg,
            BiMetricVersion min,
            BiMetricVersion max,
            BiMetricVersion decimalDistinct
    ) {
    }
}
