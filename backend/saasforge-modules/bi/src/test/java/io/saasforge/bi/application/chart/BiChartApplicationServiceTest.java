package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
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
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BiChartApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00.123456789Z");
    private final BiChartRepository chartRepository = mock(BiChartRepository.class);
    private final BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final AtomicLong ids = new AtomicLong(1000L);
    private BiChartApplicationService service;

    @BeforeEach
    void setUp() {
        service = new BiChartApplicationService(
                chartRepository, datasetRepository, semanticRepository,
                new BiChartValidator(Clock.fixed(NOW, ZoneOffset.UTC)),
                new BiResultShaper(), Clock.fixed(NOW, ZoneOffset.UTC),
                ids::incrementAndGet, transactions, metrics);
    }

    @Test
    void trustedContextCreatesStableAndInitialDraftAtomicallyWithCurrentPins() {
        stubCurrentDependencies();
        doAnswer(invocation -> {
            assertThat(transactions.inside()).isTrue();
            return null;
        }).when(chartRepository).insert(any());
        doAnswer(invocation -> {
            assertThat(transactions.inside()).isTrue();
            return null;
        }).when(chartRepository).insertDraftAggregate(any());

        BiChartApplicationService.ChartCreation created = service.create(
                context(), createCommand());

        assertThat(created.chart().appId()).isEqualTo(1L);
        assertThat(created.chart().enabled()).isFalse();
        assertThat(created.chart().createdBy()).isEqualTo(701L);
        assertThat(created.draft().datasetVersionId()).isEqualTo(200L);
        assertThat(created.draft().dimensionBindings().getFirst().dimensionVersionId())
                .isEqualTo(301L);
        assertThat(created.draft().metricBindings().getFirst().metricVersionId())
                .isEqualTo(401L);
        InOrder locks = inOrder(datasetRepository, semanticRepository);
        locks.verify(datasetRepository).lock(1L, 20L);
        locks.verify(semanticRepository).lockDimensions(1L, List.of(31L));
        locks.verify(semanticRepository).lockMetrics(1L, List.of(41L));
        verify(semanticRepository, never()).lockDimension(anyLong(), anyLong());
        verify(semanticRepository, never()).lockMetric(anyLong(), anyLong());
        verify(chartRepository).insert(created.chart());
        verify(chartRepository).insertDraftAggregate(created.draft());
        assertThat(transactions.calls()).isOne();
    }

    @Test
    void rejectsMetricPublicationBetweenSelectionAndSaveWithoutReplacingTheDraft() {
        stubCurrentDependencies();
        when(semanticRepository.lockMetrics(1L, List.of(41L))).thenReturn(List.of(new BiMetric(
                41L, 1L, 20L, "TOTAL", "Total", null, 402L, true,
                701L, 701L, NOW.minusSeconds(100), NOW, 1L)));
        assertCode(() -> service.create(context(), createCommand()), "BI_CHART_DEPENDENCY_CHANGED");
        BiChartVersion current = draftChart();
        when(chartRepository.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(current));
        assertCode(() -> service.updateDraft(context(), new BiChartApplicationService.UpdateDraftCommand(
                500L, current.versionNo(), 200L, BiChartType.BAR, createCommand().dimensions(), createCommand().metrics(),
                null, 10, style())), "BI_CHART_DEPENDENCY_CHANGED");
        verify(chartRepository, never()).insert(any());
        verify(chartRepository, never()).replaceDraftAggregate(any(), anyLong());
    }

    @Test
    void savesReviewedColumnsInUserOrderWithOneBatchOfStableLocksPerKind() {
        stubCurrentDependencies();
        List<Long> versions = List.of(402L, 401L);
        when(semanticRepository.findPinnedMetrics(1L, versions))
                .thenReturn(List.of(publishedMetric(42L, 402L), publishedMetric()));
        when(semanticRepository.lockMetrics(1L, List.of(41L, 42L)))
                .thenReturn(List.of(metricStable(), new BiMetric(
                        42L, 1L, 20L, "TAX", "Tax", null, 402L, true,
                        701L, 701L, NOW.minusSeconds(100), NOW, 1L)));
        var command = new BiChartApplicationService.CreateCommand(
                "CHART", "Chart", null, 200L, BiChartType.TABLE, List.of(),
                versions.stream().map(id -> new BiChartApplicationService.MetricBindingCommand(
                        id, BiChartMetricRole.TABLE_COLUMN)).toList(),
                null, null, style());

        var created = service.create(context(), command);
        assertThat(created.draft().metricBindings()).extracting(binding -> binding.metricVersionId())
                .containsExactlyElementsOf(versions);
        verify(semanticRepository).findPinnedMetrics(1L, versions);
        verify(semanticRepository).lockMetrics(1L, List.of(41L, 42L));
        verify(semanticRepository, never()).lockMetric(anyLong(), anyLong());
    }

    @Test
    void rejectsAnIncompleteBatchBeforeWriting() {
        stubCurrentDependencies();
        when(semanticRepository.lockDimensions(1L, List.of(31L))).thenReturn(List.of());
        assertCode(() -> service.create(context(), createCommand()), "BI_CHART_DEPENDENCY_CHANGED");
        verify(chartRepository, never()).insert(any());
    }

    @Test
    void rejectsAChangedDatasetAndMissingExplicitVersion() {
        stubCurrentDependencies();
        var input = createCommand();
        assertCode(() -> service.create(context(), new BiChartApplicationService.CreateCommand(
                "CHART", "Chart", null, 199L, BiChartType.BAR,
                input.dimensions(), input.metrics(), null, null, style())), "BI_CHART_DATASET_CHANGED");
        assertThatThrownBy(() -> new BiChartApplicationService.CreateCommand(
                "CHART", "Chart", null, null, BiChartType.BAR,
                input.dimensions(), input.metrics(), null, null, style()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(chartRepository, never()).insert(any());
    }

    @Test
    void customerAndInvalidMetadataFailBeforeIdsOrRepositoryAccess() {
        SecurityContext customer = new SecurityContext(
                context().tenantContext(), context().appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 9L, "Customer", null),
                Set.of(), Set.of(), List.of(), context().traceId());

        assertCode(() -> service.create(customer, createCommand()), "BI_CONTEXT_INVALID");
        assertThatThrownBy(() -> service.create(context(), new BiChartApplicationService.CreateCommand(
                "X".repeat(65), "Chart", null, 20L, BiChartType.BAR,
                createCommand().dimensions(), createCommand().metrics(), null, null,
                style())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(ids.get()).isEqualTo(1000L);
        verifyNoInteractions(chartRepository, datasetRepository, semanticRepository);
    }

    @Test
    void metadataEnableDisableUseStableCasAndExactDependencyClosure() {
        stubCurrentDependencies();
        BiChart stable = stableChart(500L, false, 3L);
        when(chartRepository.find(1L, 50L)).thenReturn(Optional.of(stable));
        when(chartRepository.lock(1L, 50L)).thenReturn(Optional.of(stable));
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(publishedChart()));
        when(chartRepository.updateChartMetadata(
                1L, 50L, "Renamed", null, 701L, NOW, 3L)).thenReturn(true);
        when(chartRepository.updateChartEnabled(
                1L, 50L, true, 701L, NOW, 3L)).thenReturn(true);
        when(chartRepository.updateChartEnabled(
                1L, 50L, false, 701L, NOW, 3L)).thenReturn(true);

        service.updateMetadata(context(), new BiChartApplicationService.UpdateMetadataCommand(
                50L, "Renamed", null, 3L));
        service.enable(context(), 50L, 3L);
        service.disable(context(), 50L, 3L);

        verify(chartRepository).updateChartEnabled(1L, 50L, true, 701L, NOW, 3L);
        verify(chartRepository).updateChartEnabled(1L, 50L, false, 701L, NOW, 3L);
    }

    @Test
    void createDraftLocksStableAndClonesItsExactFinalPublishedSnapshot() {
        BiChart stable = stableChart(500L, false, 4L);
        BiChartVersion published = publishedChart();
        when(chartRepository.lock(1L, 50L)).thenReturn(Optional.of(stable));
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(published));

        BiChartVersion draft = service.createDraft(context(), 50L);

        assertThat(draft.revisionNo()).isEqualTo(2);
        assertThat(draft.datasetVersionId()).isEqualTo(published.datasetVersionId());
        assertThat(draft.dimensionBindings()).isEqualTo(published.dimensionBindings());
        assertThat(draft.validation()).isNull();
        verify(chartRepository).insertDraftAggregate(draft);
        verify(chartRepository, never()).findCurrentPublishedAggregate(anyLong(), anyLong());
    }

    @Test
    void createDraftReusesExistingDraftInsteadOfCreatingAnotherOne() {
        BiChartVersion existing = draftChart();
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(500L, false, 4L)));
        when(chartRepository.findDraftAggregate(1L, 50L)).thenReturn(Optional.of(existing));

        BiChartVersion reused = service.createDraft(context(), 50L);

        assertThat(reused).isSameAs(existing);
        verify(chartRepository).lock(1L, 50L);
        verify(chartRepository, never()).insertDraftAggregate(any());
    }

    @Test
    void updateRepinsCurrentStableDependenciesAndValidationUsesLockedDraftCas() {
        stubCurrentDependencies();
        BiChartVersion current = draftChart();
        when(chartRepository.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(current));
        when(chartRepository.lockDraftAggregate(1L, 500L)).thenReturn(Optional.of(current));
        when(chartRepository.replaceDraftAggregate(any(), anyLong())).thenReturn(true);
        when(chartRepository.saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong()))
                .thenReturn(true);

        BiChartVersion updated = service.updateDraft(context(),
                new BiChartApplicationService.UpdateDraftCommand(
                        500L, current.versionNo(), 200L, BiChartType.BAR,
                        createCommand().dimensions(), createCommand().metrics(),
                        null, 10, style()));
        when(chartRepository.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(updated));
        when(chartRepository.lockDraftAggregate(1L, 500L)).thenReturn(Optional.of(updated));
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(null, false, 0L)));
        BiValidationResult validation = service.validate(context(),
                new BiChartApplicationService.ValidateCommand(
                        updated.versionId(), updated.versionNo()));

        assertThat(updated.validation()).isNull();
        assertThat(updated.datasetVersionId()).isEqualTo(200L);
        assertThat(validation.valid()).isTrue();
        verify(metrics).recordValidation(
                BiResourceType.CHART, BiMetrics.ValidationOutcome.VALID);
        verify(chartRepository).replaceDraftAggregate(updated, current.versionNo());
        verify(chartRepository).saveValidation(1L, updated.versionId(), validation, 701L, NOW, updated.versionNo());
    }

    @Test
    void previewUsesTrustedRowsWithoutPersistenceAndPublishReturnsFreshReload() {
        stubCurrentDependencies();
        BiChartVersion validatedDraft = validated(draftChart());
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(validatedDraft));
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(null, false, 0L)));
        when(chartRepository.lockDraftAggregate(1L, 500L))
                .thenReturn(Optional.of(validatedDraft));
        BiChartData preview = service.preview(context(),
                new BiChartApplicationService.PreviewCommand(
                        500L, validatedDraft.versionNo(), List.of(),
                        new BiDatasetQueryResult(List.of("region", "amount"), List.of(), NOW)));
        assertThat(preview.categories()).isEmpty();
        verify(chartRepository, never()).replaceDraftAggregate(any(), anyLong());
        verify(chartRepository, never()).saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong());

        BiChartVersion publishedExpected = validatedDraft.publish(701L, NOW);
        BiChartVersion persisted = new BiChartVersion(
                publishedExpected.versionId(), publishedExpected.appId(),
                publishedExpected.chartId(), publishedExpected.revisionNo(),
                BiVersionStatus.PUBLISHED, publishedExpected.datasetVersionId(),
                publishedExpected.chartType(), publishedExpected.dimensionBindings(),
                publishedExpected.metricBindings(), publishedExpected.sort(),
                publishedExpected.topN(), publishedExpected.style(),
                publishedExpected.contentDigest(), publishedExpected.validation(),
                publishedExpected.audit(), publishedExpected.versionNo() + 1);
        when(chartRepository.publish(1L, 50L, publishedExpected, null, 0L)).thenReturn(true);
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(validatedDraft), Optional.of(persisted));

        BiChartVersion actual = service.publish(context(),
                new BiChartApplicationService.PublishCommand(500L,
                        validatedDraft.versionNo(), 0L));

        assertThat(actual).isEqualTo(persisted);
        verify(metrics).recordPublish(
                BiResourceType.CHART, BiMetrics.PublishOutcome.SUCCESS);
    }

    @Test
    void previewFreshlyValidatesAnUnvalidatedDraftInMemoryWithoutPersistence() {
        stubCurrentDependencies();
        BiChartVersion unvalidated = draftChart();
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(unvalidated));
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(null, false, 0L)));
        when(chartRepository.lockDraftAggregate(1L, 500L))
                .thenReturn(Optional.of(unvalidated));

        BiChartData preview = service.preview(context(),
                new BiChartApplicationService.PreviewCommand(
                        500L, unvalidated.versionNo(), List.of(),
                        new BiDatasetQueryResult(
                                List.of("region", "amount"), List.of(), NOW)));

        assertThat(preview.categories()).isEmpty();
        verify(chartRepository).lockDraftAggregate(1L, 500L);
        verify(chartRepository, never()).replaceDraftAggregate(any(), anyLong());
        verify(chartRepository, never()).saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong());
    }

    @Test
    void previewRejectsAConcurrentDraftUpdateInsteadOfShapingTheOldSnapshot() {
        stubCurrentDependencies();
        BiChartVersion snapshot = draftChart();
        BiChartVersion concurrentlyUpdated = new BiChartVersion(
                snapshot.versionId(), snapshot.appId(), snapshot.chartId(),
                snapshot.revisionNo(), snapshot.status(), snapshot.datasetVersionId(),
                snapshot.chartType(), snapshot.dimensionBindings(), snapshot.metricBindings(),
                snapshot.sort(), snapshot.topN(), snapshot.style(), snapshot.contentDigest(),
                null, snapshot.audit(), snapshot.versionNo() + 1L);
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(snapshot));
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(null, false, 0L)));
        when(chartRepository.lockDraftAggregate(1L, 500L))
                .thenReturn(Optional.of(concurrentlyUpdated));

        assertCode(() -> service.preview(context(),
                new BiChartApplicationService.PreviewCommand(
                        500L, snapshot.versionNo(), List.of(),
                        new BiDatasetQueryResult(
                                List.of("region", "amount"), List.of(), NOW))),
                "BI_VERSION_CONFLICT");

        verify(chartRepository).lockDraftAggregate(1L, 500L);
        verify(chartRepository, never()).saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong());
    }

    @Test
    void validationUsesTheGlobalDependencyChartDraftLockOrder() {
        stubCurrentDependencies();
        BiChartVersion draft = draftChart();
        when(chartRepository.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(draft));
        when(chartRepository.lock(1L, 50L))
                .thenReturn(Optional.of(stableChart(null, false, 0L)));
        when(chartRepository.lockDraftAggregate(1L, 500L)).thenReturn(Optional.of(draft));
        when(chartRepository.saveValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong()))
                .thenReturn(true);

        service.validate(context(), new BiChartApplicationService.ValidateCommand(
                draft.versionId(), draft.versionNo()));

        InOrder locks = inOrder(datasetRepository, semanticRepository, chartRepository);
        locks.verify(datasetRepository).lock(1L, 20L);
        locks.verify(semanticRepository).lockDimension(1L, 31L);
        locks.verify(semanticRepository).lockMetric(1L, 41L);
        locks.verify(chartRepository).lock(1L, 50L);
        locks.verify(chartRepository).lockDraftAggregate(1L, 500L);
    }

    @Test
    void persistenceDetailsAreBoundedAndDiscardUsesExpectedVersion() {
        when(chartRepository.find(1L, 50L)).thenThrow(
                new DataAccessResourceFailureException(
                        "jdbc:postgresql://user:password@secret/bi"));
        assertThatThrownBy(() -> service.disable(context(), 50L, 0L))
                .isInstanceOfSatisfying(BiRuntimeException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_PERSISTENCE_UNAVAILABLE");
                    assertThat(error.getMessage()).doesNotContain("jdbc", "password", "secret");
                });

        BiChartVersion draft = draftChart();
        when(chartRepository.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(draft));
        when(chartRepository.lockDraftAggregate(1L, 500L)).thenReturn(Optional.of(draft));
        when(chartRepository.discardDraft(1L, 500L, draft.versionNo())).thenReturn(true);
        service.discardDraft(context(), new BiChartApplicationService.DiscardDraftCommand(
                500L, draft.versionNo()));
        verify(chartRepository).discardDraft(1L, 500L, draft.versionNo());
    }

    private void stubCurrentDependencies() {
        BiDatasetVersion dataset = publishedDataset();
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(datasetStable(dataset)));
        when(datasetRepository.findPinnedAggregate(1L, 200L)).thenReturn(Optional.of(dataset));
        when(semanticRepository.lockDimension(1L, 31L))
                .thenReturn(Optional.of(dimensionStable()));
        when(semanticRepository.findPinnedDimension(1L, 301L))
                .thenReturn(Optional.of(publishedDimension()));
        when(semanticRepository.lockMetric(1L, 41L)).thenReturn(Optional.of(metricStable()));
        when(semanticRepository.findPinnedMetric(1L, 401L))
                .thenReturn(Optional.of(publishedMetric()));
        when(semanticRepository.lockDimensions(1L, List.of(31L))).thenReturn(List.of(dimensionStable()));
        when(semanticRepository.lockMetrics(1L, List.of(41L))).thenReturn(List.of(metricStable()));
        when(semanticRepository.findPinnedDimensions(1L, List.of(301L))).thenReturn(List.of(publishedDimension()));
        when(semanticRepository.findPinnedMetrics(1L, List.of(401L))).thenReturn(List.of(publishedMetric()));
    }

    private static BiChartApplicationService.CreateCommand createCommand() {
        return new BiChartApplicationService.CreateCommand(
                "CHART", "Chart", null, 200L, BiChartType.BAR,
                List.of(new BiChartApplicationService.DimensionBindingCommand(
                        301L, BiChartDimensionRole.CATEGORY, null)),
                List.of(new BiChartApplicationService.MetricBindingCommand(
                        401L, BiChartMetricRole.VALUE)),
                null, 10, style());
    }

    private static BiChartStyle style() {
        return new BiChartStyle(true, true, false, List.of("#112233"), 2);
    }

    private static BiChartVersion draftChart() {
        return BiChartVersion.draft(
                500L, 1L, 50L, 1, 200L, BiChartType.BAR,
                List.of(new io.saasforge.bi.domain.chart.BiChartDimensionBinding(
                        301L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new io.saasforge.bi.domain.chart.BiChartMetricBinding(
                        401L, BiChartMetricRole.VALUE, 0)), null, 10, style(),
                701L, NOW.minusSeconds(1));
    }

    private static BiChartVersion validated(BiChartVersion draft) {
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
    }

    private static BiChartVersion publishedChart() {
        return validated(draftChart()).publish(701L, NOW);
    }

    private static BiChart stableChart(Long currentVersionId, boolean enabled, long versionNo) {
        return new BiChart(
                50L, 1L, "CHART", "Chart", null, currentVersionId, enabled,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(1), versionNo);
    }

    private static BiDataset datasetStable(BiDatasetVersion version) {
        return new BiDataset(
                20L, 1L, "DATA", "Data", null, version.versionId(), true,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
    }

    private static BiDimension dimensionStable() {
        return new BiDimension(
                31L, 1L, 20L, "REGION", "Region", null, 301L, true,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
    }

    private static BiMetric metricStable() {
        return new BiMetric(
                41L, 1L, 20L, "TOTAL", "Total", null, 401L, true,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
    }

    private static BiDimensionVersion publishedDimension() {
        BiDimensionVersion draft = BiDimensionVersion.draft(
                301L, 1L, 31L, 1, 20L, 200L, "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IN,
                        DimensionFilterOperator.IS_NULL), null, null, "ASC",
                701L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(701L, NOW.minusSeconds(80));
    }

    private static BiMetricVersion publishedMetric() {
        return publishedMetric(41L, 401L);
    }

    private static BiMetricVersion publishedMetric(Long metricId, Long versionId) {
        BiMetricVersion draft = BiMetricVersion.draft(
                versionId, 1L, metricId, 1, 20L, 200L, "amount",
                MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null,
                MetricEmptyValuePolicy.ZERO, 701L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(701L, NOW.minusSeconds(80));
    }

    private static BiDatasetVersion publishedDataset() {
        BiPublishedQuery query = new BiPublishedQuery(21L, "chart_query", 22L, 1, "a".repeat(64), 31L, 32L, "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},"
                        + "{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query, List.of(), 100, 10, 180,
                701L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(701L, NOW.minusSeconds(80));
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "ADMIN", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo(code));
    }

    private static final class RecordingTransactions implements TransactionOperations {
        private boolean inside;
        private int calls;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            calls++;
            inside = true;
            try {
                return action.doInTransaction(mock(TransactionStatus.class));
            } finally {
                inside = false;
            }
        }

        boolean inside() {
            return inside;
        }

        int calls() {
            return calls;
        }
    }
}
