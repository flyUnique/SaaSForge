package io.saasforge.bi.domain;

import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiVersionAudit;

import java.lang.reflect.InvocationTargetException;
import java.time.Instant;
import java.util.List;

/** Real native definitions shared only by maintenance audit tests. */
public final class BiMaintenanceAuditFixtures {
    public static final Instant NOW = Instant.parse("2026-10-08T01:00:00Z");
    public static final Long CREATOR = 701L;
    public static final Long EDITOR = 702L;

    private BiMaintenanceAuditFixtures() { }

    public enum Kind {
        DATASET, DIMENSION, METRIC, CHART, DASHBOARD;

        public Object draft() {
            return switch (this) {
                case DATASET -> BiDatasetVersion.draft(11L, 2L, 12L, 1, query(), List.of(),
                        100, 10, 180, CREATOR, NOW);
                case DIMENSION -> BiDimensionVersion.draft(11L, 2L, 12L, 1, 13L, 14L,
                        "category", DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                        List.of(), null, TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                        null, null, null, CREATOR, NOW);
                case METRIC -> BiMetricVersion.draft(11L, 2L, 12L, 1, 13L, 14L, null,
                        MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER, null, null,
                        MetricEmptyValuePolicy.ZERO, CREATOR, NOW);
                case CHART -> BiChartVersion.draft(11L, 2L, 12L, 1, 14L, BiChartType.TABLE,
                        List.of(), List.of(), null, null, style(), CREATOR, NOW);
                case DASHBOARD -> BiDashboardVersion.draft(11L, 2L, 12L, 1, "Overview",
                        null, null, null, DashboardLayout.standard(), List.of(), List.of(),
                        List.of(), CREATOR, NOW);
            };
        }

        public Object edited() {
            Object version = draft();
            Instant now = NOW.plusSeconds(1);
            return switch (this) {
                case DATASET -> ((BiDatasetVersion) version).edit(query(), List.of(), 100, 10, 180, EDITOR, now);
                case DIMENSION -> ((BiDimensionVersion) version).edit(13L, 14L, "category",
                        DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                        TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ), null, null,
                        null, EDITOR, now);
                case METRIC -> ((BiMetricVersion) version).edit(13L, 14L, null,
                        MetricAggregation.COUNT_ROWS, DimensionValueType.INTEGER, null, null,
                        MetricEmptyValuePolicy.ZERO, EDITOR, now);
                case CHART -> ((BiChartVersion) version).edit(14L, BiChartType.TABLE,
                        List.of(), List.of(), null, null, style(), EDITOR, now);
                case DASHBOARD -> ((BiDashboardVersion) version).edit("Overview", null, null,
                        null, DashboardLayout.standard(), List.of(), List.of(), List.of(), EDITOR, now);
            };
        }
    }

    public static BiVersionAudit audit(Object version) {
        return (BiVersionAudit) invoke(version, "audit", new Class<?>[0]);
    }

    public static String digest(Object version) {
        return (String) invoke(version, "contentDigest", new Class<?>[0]);
    }

    public static Object invoke(Object target, String method, Class<?>[] types, Object... arguments) {
        try {
            return target.getClass().getMethod(method, types).invoke(target, arguments);
        } catch (NoSuchMethodException exception) {
            throw new AssertionError("Missing independent BI maintenance actor contract: "
                    + target.getClass().getSimpleName() + "." + method, exception);
        } catch (IllegalAccessException exception) {
            throw new AssertionError(exception);
        } catch (InvocationTargetException exception) {
            if (exception.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new AssertionError(exception.getCause());
        }
    }

    private static BiPublishedQuery query() {
        return new BiPublishedQuery(21L, "REPORTING_QUERY", 22L, 1, "a".repeat(64), 31L, 32L,
                "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}",
                "[{\"name\":\"value\",\"type\":\"integer\"}]", 1000, 30,
                "order:order", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static BiChartStyle style() {
        return new BiChartStyle(true, true, false, List.of(), null);
    }
}
