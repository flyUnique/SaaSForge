package io.saasforge.bi.domain.semantic;

import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiSemanticVersionTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-11T08:00:00Z");

    @Test
    void stableResourcesStartDisabledAndRetainDatasetOwnership() {
        BiDimension dimension = BiDimension.create(
                10L, 1L, 20L, "CREATED_AT", "Created at", null, 30L, CREATED_AT);
        BiMetric metric = BiMetric.create(
                11L, 1L, 20L, "TOTAL", "Total", null, 30L, CREATED_AT);

        assertThat(dimension.datasetId()).isEqualTo(20L);
        assertThat(dimension.currentPublishedVersionId()).isNull();
        assertThat(dimension.enabled()).isFalse();
        assertThat(dimension.versionNo()).isZero();
        assertThat(metric.datasetId()).isEqualTo(20L);
        assertThat(metric.currentPublishedVersionId()).isNull();
        assertThat(metric.enabled()).isFalse();
    }

    @Test
    void stableDimensionAndMetricTextBoundariesAreSymmetric() {
        String maximumCode = "A".repeat(64);
        String maximumName = "N".repeat(120);
        String maximumDescription = "D".repeat(500);

        assertThatCode(() -> BiDimension.create(
                10L, 1L, 20L, maximumCode, maximumName, maximumDescription,
                30L, CREATED_AT)).doesNotThrowAnyException();
        assertThatCode(() -> BiMetric.create(
                11L, 1L, 20L, maximumCode, maximumName, maximumDescription,
                30L, CREATED_AT)).doesNotThrowAnyException();

        assertStableTextRejected("A".repeat(65), "Name", null);
        assertStableTextRejected("CODE", "N".repeat(121), null);
        assertStableTextRejected("CODE", "Name", "D".repeat(501));
        assertStableTextRejected("CODE", " Name", null);
    }

    @Test
    void dimensionTimeZoneMustBeAnExplicitAvailableIanaId() {
        assertThatCode(() -> datetimeDraft(
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.EQ))).doesNotThrowAnyException();
        assertThatCode(() -> datetimeDraft(
                List.of(TimeGranularity.DAY), "Europe/London",
                List.of(DimensionFilterOperator.EQ))).doesNotThrowAnyException();

        for (String fixedOrCustomOffset : List.of(
                "+08:00", "GMT+08:00", "UTC+08:00", "America/Coyhaique")) {
            assertThatThrownBy(() -> datetimeDraft(
                    List.of(TimeGranularity.DAY), fixedOrCustomOffset,
                    List.of(DimensionFilterOperator.EQ)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("IANA Zone ID");
        }
    }

    @Test
    void datetimeDimensionRequiresExplicitAnalysisTimeZone() {
        assertThatThrownBy(() -> datetimeDraft(List.of(TimeGranularity.DAY), null,
                List.of(DimensionFilterOperator.EQ)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("analysisTimeZone");
    }

    @Test
    void dimensionDraftCanonicalizesListsAndDigestWithExplicitDatetimeZone() {
        BiDimensionVersion first = datetimeDraft(
                List.of(TimeGranularity.YEAR, TimeGranularity.DAY, TimeGranularity.WEEK),
                "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.IS_NULL, DimensionFilterOperator.EQ,
                        DimensionFilterOperator.BETWEEN));
        BiDimensionVersion second = datetimeDraft(
                List.of(TimeGranularity.WEEK, TimeGranularity.YEAR, TimeGranularity.DAY),
                "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.BETWEEN, DimensionFilterOperator.IS_NULL,
                        DimensionFilterOperator.EQ));

        assertThat(first.analysisTimeZone()).isEqualTo("Asia/Hong_Kong");
        assertThat(first.timeGranularities()).containsExactly(
                TimeGranularity.DAY, TimeGranularity.WEEK, TimeGranularity.YEAR);
        assertThat(first.allowedFilterOperators()).containsExactly(
                DimensionFilterOperator.EQ,
                DimensionFilterOperator.BETWEEN,
                DimensionFilterOperator.IS_NULL);
        assertThat(first.contentDigest()).isEqualTo(second.contentDigest())
                .isEqualTo(first.recalculateContentDigest())
                .isEqualTo("78d1d18faf778d9fb74c250b9acd084ae448b9784a271e437b7e901072df3129");
        assertThat(first.temporalSemantics()).isEqualTo(TemporalSemantics.ISO_V1);
        assertThat(first.status()).isEqualTo(BiVersionStatus.DRAFT);
        assertThat(first.validation()).isNull();
        assertThat(first.audit().createdBy()).isEqualTo(30L);
    }

    @Test
    void dimensionRejectsDuplicateOrIncompatibleTimeFilterAndDisplayConfiguration() {
        assertThatThrownBy(() -> datetimeDraft(
                List.of(TimeGranularity.DAY, TimeGranularity.DAY),
                "Asia/Hong_Kong", List.of(DimensionFilterOperator.EQ)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> datetimeDraft(
                List.of(TimeGranularity.DAY),
                "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.EQ)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.STRING, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), null,
                List.of(DimensionFilterOperator.EQ), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, List.of(DimensionFilterOperator.BETWEEN),
                null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.DATE, DimensionSemanticType.TIME,
                List.of(), null, List.of(DimensionFilterOperator.EQ),
                null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.DATE, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.EQ), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, List.of(DimensionFilterOperator.EQ),
                " ", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, List.of(DimensionFilterOperator.EQ),
                null, "x".repeat(121), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> dimensionDraft(
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, List.of(DimensionFilterOperator.EQ),
                null, null, "RANDOM"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void metricDraftEnforcesExactAggregationResultAndEmptyValueMatrix() {
        assertThatThrownBy(() -> metricDraft(
                "amount", MetricAggregation.COUNT_ROWS,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO))
                .hasMessage("COUNT_ROWS must not declare sourceColumn");
        assertThatThrownBy(() -> metricDraft(
                null, MetricAggregation.COUNT,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO))
                .hasMessage("COUNT requires sourceColumn");
        assertThatThrownBy(() -> metricDraft(
                "amount", MetricAggregation.COUNT,
                DimensionValueType.DECIMAL, MetricEmptyValuePolicy.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metricDraft(
                "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metricDraft(
                "amount", MetricAggregation.AVG,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.NULL))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(metricDraft(null, MetricAggregation.COUNT_ROWS,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO).sourceColumn()).isNull();
        assertThat(metricDraft("amount", MetricAggregation.SUM,
                DimensionValueType.INTEGER, MetricEmptyValuePolicy.ZERO).resultType())
                .isEqualTo(DimensionValueType.INTEGER);
        assertThat(metricDraft("amount", MetricAggregation.AVG,
                DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL).resultType())
                .isEqualTo(DimensionValueType.DECIMAL);
        assertThat(metricDraft("amount", MetricAggregation.MIN,
                DimensionValueType.DECIMAL, MetricEmptyValuePolicy.NULL).emptyValuePolicy())
                .isEqualTo(MetricEmptyValuePolicy.NULL);
    }

    @Test
    void editClearsValidationAndCloneCopiesOnlyPublishedDefinition() {
        BiDimensionVersion published = validated(datetimeDraft(
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong",
                List.of(DimensionFilterOperator.EQ)))
                .publish(31L, CREATED_AT.plusSeconds(20));
        BiDimensionVersion clone = published.cloneDraft(
                101L, 2, 32L, CREATED_AT.plusSeconds(30));
        BiDimensionVersion edited = clone.edit(
                20L, 202L, "created_at", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH),
                "Europe/London", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.GTE), null, "yyyy-MM", "DESC",
                32L, CREATED_AT.plusSeconds(40));

        assertThat(clone.status()).isEqualTo(BiVersionStatus.DRAFT);
        assertThat(clone.revisionNo()).isEqualTo(2);
        assertThat(clone.validation()).isNull();
        assertThat(clone.audit().publishedAt()).isNull();
        assertThat(edited.datasetVersionId()).isEqualTo(202L);
        assertThat(edited.validation()).isNull();
        assertThat(edited.versionNo()).isEqualTo(1L);
        assertThat(edited.contentDigest())
                .isNotEqualTo(clone.contentDigest())
                .isEqualTo(edited.recalculateContentDigest());
    }

    @Test
    void onlyDraftIsEditableAndPublicationRequiresCurrentValidationAndMonotonicAudit() {
        BiMetricVersion draft = metricDraft(
                "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, MetricEmptyValuePolicy.ZERO);
        assertThatThrownBy(() -> draft.publish(31L, CREATED_AT.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), CREATED_AT.minusSeconds(1)), 7L, CREATED_AT.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);

        BiMetricVersion published = validated(draft).publish(
                31L, CREATED_AT.plusSeconds(20));
        assertThat(published.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThatThrownBy(() -> published.edit(
                20L, 202L, "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, "#,##0", "HKD",
                MetricEmptyValuePolicy.ZERO, 31L, CREATED_AT.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> published.archive(7L, CREATED_AT.plusSeconds(19)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(published.archive(7L, CREATED_AT.plusSeconds(21)).status())
                .isEqualTo(BiVersionStatus.ARCHIVED);
    }

    private static BiDimensionVersion datetimeDraft(
            List<TimeGranularity> granularities,
            String zone,
            List<DimensionFilterOperator> operators
    ) {
        return dimensionDraft(
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                granularities, zone, operators, null, "yyyy-MM-dd", "ASC");
    }

    private static BiDimensionVersion dimensionDraft(
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> granularities,
            String zone,
            List<DimensionFilterOperator> operators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) {
        return BiDimensionVersion.draft(
                100L, 1L, 10L, 1, 20L, 200L, "created_at",
                valueType, semanticType, granularities, zone, TemporalSemantics.ISO_V1,
                operators, nullLabel, displayFormat, defaultSort, 30L, CREATED_AT);
    }

    private static BiMetricVersion metricDraft(
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
        return BiMetricVersion.draft(
                110L, 1L, 11L, 1, 20L, 200L, sourceColumn, aggregation,
                resultType, "#,##0", "HKD", emptyValuePolicy, 30L, CREATED_AT);
    }

    private static BiDimensionVersion validated(BiDimensionVersion draft) {
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), CREATED_AT.plusSeconds(10)), 7L, CREATED_AT.plusSeconds(10));
    }

    private static BiMetricVersion validated(BiMetricVersion draft) {
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), CREATED_AT.plusSeconds(10)), 7L, CREATED_AT.plusSeconds(10));
    }

    private static void assertStableTextRejected(
            String code,
            String name,
            String description
    ) {
        assertThatThrownBy(() -> BiDimension.create(
                10L, 1L, 20L, code, name, description, 30L, CREATED_AT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiMetric.create(
                11L, 1L, 20L, code, name, description, 30L, CREATED_AT))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
