package io.saasforge.bi.domain.chart;

import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiChartVersionTest {

    private static final Instant CREATED = Instant.parse("2026-08-11T08:00:00Z");

    @Test
    void stableStartsDisabledAndEnforcesExactTextBounds() {
        BiChart chart = BiChart.create(1L, 2L, "A".repeat(64), "N".repeat(120),
                "D".repeat(500), 3L, CREATED);

        assertThat(chart.enabled()).isFalse();
        assertThat(chart.currentPublishedVersionId()).isNull();
        assertThatThrownBy(() -> BiChart.create(
                1L, 2L, "A".repeat(65), "N", null, 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiChart.create(
                1L, 2L, "OK", "N".repeat(121), null, 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiChart.create(
                1L, 2L, "OK", "N", "D".repeat(501), 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void draftEditValidationPublicationAndArchiveAreImmutableAndMonotonic() {
        BiChartVersion draft = draft();
        String originalDigest = draft.contentDigest();

        BiChartVersion edited = draft.edit(
                20L, BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        31L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(41L, BiChartMetricRole.VALUE, 0)),
                new BiChartSort(BiChartSortTarget.METRIC, 0,
                        BiSortDirection.DESC, BiNullOrder.LAST),
                25,
                new BiChartStyle(true, true, false, List.of("#112233"), 2),
                9L, CREATED.plusSeconds(1));

        assertThat(edited.contentDigest()).isNotEqualTo(originalDigest);
        assertThat(edited.validation()).isNull();
        assertThat(draft.chartType()).isEqualTo(BiChartType.LINE);

        BiValidationResult valid = new BiValidationResult(
                true, edited.contentDigest(), List.of(), CREATED.plusSeconds(2));
        BiChartVersion validated = edited.withValidation(valid, 7L, CREATED.plusSeconds(2));
        BiChartVersion published = validated.publish(9L, CREATED.plusSeconds(3));
        BiChartVersion archived = published.archive(7L, CREATED.plusSeconds(4));

        assertThat(validated.status()).isEqualTo(BiVersionStatus.DRAFT);
        assertThat(published.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(archived.status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(published.audit().publishedAt()).isEqualTo(CREATED.plusSeconds(3));
        assertThatThrownBy(() -> published.edit(
                20L, BiChartType.KPI, List.of(), List.of(), null, null,
                new BiChartStyle(false, true, false, List.of(), null),
                9L, CREATED.plusSeconds(4)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> validated.publish(9L, CREATED.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void clonePreservesExactPinnedVersionsButEditAcceptsResolvedCurrentVersions() {
        BiChartVersion published = draft()
                .withValidation(new BiValidationResult(
                        true, draft().contentDigest(), List.of(), CREATED.plusSeconds(1)), 7L, CREATED.plusSeconds(1))
                .publish(9L, CREATED.plusSeconds(2));

        BiChartVersion clone = published.cloneDraft(101L, 2, 10L, CREATED.plusSeconds(3));

        assertThat(clone.datasetVersionId()).isEqualTo(published.datasetVersionId());
        assertThat(clone.dimensionBindings()).isEqualTo(published.dimensionBindings());
        assertThat(clone.metricBindings()).isEqualTo(published.metricBindings());
        assertThat(clone.validation()).isNull();
        assertThat(clone.revisionNo()).isEqualTo(2);
    }

    @Test
    void bindingsRolesGranularitySortStyleAndTopNAreExactAndCanonical() {
        assertThatThrownBy(() -> new BiChartDimensionBinding(
                0L, BiChartDimensionRole.CATEGORY, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiChartMetricBinding(
                0L, BiChartMetricRole.VALUE, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiChartVersion.draft(
                11L, 2L, 3L, 1, 20L, BiChartType.LINE,
                List.of(
                        new BiChartDimensionBinding(31L, BiChartDimensionRole.CATEGORY, 0, null),
                        new BiChartDimensionBinding(31L, BiChartDimensionRole.CATEGORY, 1, null)),
                List.of(new BiChartMetricBinding(41L, BiChartMetricRole.VALUE, 0)),
                null, null, style(), 9L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiChartStyle(
                true, true, true, List.of("red"), 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiChartStyle(
                true, true, true, List.of("#112233", "#112233"), 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiChartStyle(
                true, true, true, List.of(), 9))
                .isInstanceOf(IllegalArgumentException.class);
        BiChartStyle metricCards = new BiChartStyle(
                false, true, false, List.of(), 0,
                "metric-card-grid", "经营指标说明", "数据来源：当前系统业务表实时统计",
                "metric_name", "metric_value", 3, "人",
                Map.of("注册客户数（今日）", "人"),
                Map.of("注册客户数（今日）", "今日新增注册客户"),
                Map.of());
        assertThat(metricCards.presentation()).isEqualTo("metric-card-grid");
        assertThat(metricCards.hintByLabel()).containsEntry("注册客户数（今日）", "今日新增注册客户");
        assertThatThrownBy(() -> new BiChartStyle(
                false, true, false, List.of(), null,
                "daily-report-only", null, null, null, null, null, null,
                Map.of(), Map.of(), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiChartVersion.draft(
                11L, 2L, 3L, 1, 20L, BiChartType.LINE,
                List.of(new BiChartDimensionBinding(
                        31L, BiChartDimensionRole.CATEGORY, 0, TimeGranularity.DAY)),
                List.of(new BiChartMetricBinding(41L, BiChartMetricRole.VALUE, 0)),
                null, 1_001, style(), 9L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void digestCoversTypedDefinitionAndNotLifecycleFacts() {
        BiChartVersion draft = draft();
        BiValidationResult valid = new BiValidationResult(
                true, draft.contentDigest(), List.of(), CREATED.plusSeconds(1));
        BiChartVersion published = draft.withValidation(valid, 7L, CREATED.plusSeconds(1))
                .publish(9L, CREATED.plusSeconds(2));

        assertThat(published.contentDigest()).isEqualTo(draft.contentDigest());
        assertThat(published.recalculateContentDigest()).isEqualTo(draft.contentDigest());
        assertThat(BiChartVersion.draft(
                12L, 2L, 4L, 7, 20L, BiChartType.LINE,
                draft.dimensionBindings(), draft.metricBindings(), draft.sort(), draft.topN(),
                draft.style(), 99L, CREATED.plusSeconds(100)).contentDigest())
                .isEqualTo(draft.contentDigest());
        assertThat(BiChartVersion.draft(
                12L, 2L, 4L, 7, 20L, BiChartType.LINE,
                draft.dimensionBindings(), draft.metricBindings(), draft.sort(), 11,
                draft.style(), 99L, CREATED.plusSeconds(100)).contentDigest())
                .isNotEqualTo(draft.contentDigest());
    }

    private static BiChartVersion draft() {
        return BiChartVersion.draft(
                11L, 2L, 3L, 1, 20L, BiChartType.LINE,
                List.of(new BiChartDimensionBinding(
                        31L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(41L, BiChartMetricRole.VALUE, 0)),
                new BiChartSort(BiChartSortTarget.DIMENSION, 0,
                        BiSortDirection.ASC, BiNullOrder.LAST),
                10, style(), 9L, CREATED);
    }

    private static BiChartStyle style() {
        return new BiChartStyle(true, true, false, List.of("#112233", "#AABBCC"), 2);
    }
}
