package io.saasforge.bi.domain;

import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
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
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiVersionValidationContractTest {

    private static final String DIGEST = "a".repeat(64);
    private static final String OTHER_DIGEST = "b".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");

    @Test
    void everyResourceVersionRejectsMismatchedSuccessfulOrFailedValidation() {
        BiValidationResult successful = new BiValidationResult(true, OTHER_DIGEST, List.of(), NOW);
        BiValidationResult failed = failedValidation(OTHER_DIGEST);

        versionFactories(BiVersionStatus.DRAFT).forEach(factory -> {
            assertThatThrownBy(() -> factory.apply(successful))
                    .hasMessage("validatedDigest must match contentDigest");
            assertThatThrownBy(() -> factory.apply(failed))
                    .hasMessage("validatedDigest must match contentDigest");
        });
    }

    @Test
    void everyDraftVersionAcceptsMatchingFailedValidation() {
        BiValidationResult failed = failedValidation(DIGEST);

        assertThat(versionFactories(BiVersionStatus.DRAFT))
                .allSatisfy(factory -> assertThat(factory.apply(failed)).isNotNull());
    }

    @Test
    void everyDraftVersionAcceptsNullAsUnvalidated() {
        assertThat(versionFactories(BiVersionStatus.DRAFT))
                .allSatisfy(factory -> assertThat(factory.apply(null)).isNotNull());
    }

    @Test
    void everyPublishedVersionRejectsFailedValidation() {
        BiValidationResult failed = failedValidation(DIGEST);

        versionFactories(BiVersionStatus.PUBLISHED).forEach(factory ->
                assertThatThrownBy(() -> factory.apply(failed))
                        .hasMessage("published or archived version requires successful validation"));
    }

    private static BiValidationResult failedValidation(String digest) {
        return new BiValidationResult(false, digest, List.of(
                new BiValidationIssue("BI_INVALID", "Invalid definition", null)), NOW);
    }

    private static List<Function<BiValidationResult, Object>> versionFactories(
            BiVersionStatus status
    ) {
        BiVersionAudit audit = status == BiVersionStatus.DRAFT
                ? new BiVersionAudit(9L, null, NOW, NOW, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 9L)
                : new BiVersionAudit(9L, 10L, NOW, NOW, NOW, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 10L);
        return List.of(
                validation -> new BiDatasetVersion(
                        1L, 1L, 1L, 1, status, 2L, 3L, DIGEST, 4L, 5L, DIGEST,
                        "{}", "{}", List.of(), "order", BiDataScopeEnforcement.SQL_GUARD,
                        DIGEST, 100, 10, 180, DIGEST, validation, audit, 0),
                validation -> new BiDimensionVersion(
                        1L, 1L, 1L, 1, status, 11L, 2L, "created_at",
                        DimensionValueType.DATE, DimensionSemanticType.TIME,
                        List.of(TimeGranularity.DAY), null,
                        TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                        null, null, null,
                        DIGEST, validation, audit, 0),
                validation -> new BiMetricVersion(
                        1L, 1L, 1L, 1, status, 11L, 2L, "amount", MetricAggregation.SUM,
                        DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO,
                        DIGEST, validation, audit, 0),
                validation -> new BiChartVersion(
                        1L, 1L, 1L, 1, status, 2L, BiChartType.KPI, List.of(), List.of(),
                        null, null, new BiChartStyle(
                        false, true, false, List.of(), null), DIGEST, validation, audit, 0),
                validation -> new BiDashboardVersion(
                        1L, 1L, 1L, 1, status, "Overview", "Current status", "Description",
                        null, 12, 32, 16, List.of(), List.of(), List.of(),
                        DIGEST, validation, audit, 0)
        );
    }
}
