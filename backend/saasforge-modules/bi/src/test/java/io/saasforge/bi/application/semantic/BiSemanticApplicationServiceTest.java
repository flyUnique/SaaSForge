package io.saasforge.bi.application.semantic;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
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
import io.saasforge.bi.domain.version.BiResourceType;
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
import java.util.ArrayList;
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

class BiSemanticApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-11T10:00:00.123456789Z");

    private final BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
    private final BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final AtomicLong ids = new AtomicLong(1000L);
    private BiSemanticApplicationService service;

    @BeforeEach
    void setUp() {
        BiDatasetSchemaContract schema = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
        service = new BiSemanticApplicationService(
                semanticRepository, datasetRepository,
                new BiSemanticValidator(schema, Clock.fixed(NOW, ZoneOffset.UTC)),
                Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet, transactions,
        metrics);
    }

    @Test
    void trustedContextCreatesDimensionAndMetricAtomicallyWithCurrentDatasetPin() {
        stubCurrentDataset();
        List<Boolean> writes = new ArrayList<>();
        doAnswer(invocation -> {
            writes.add(transactions.inside());
            return null;
        }).when(semanticRepository).insertDimension(any());
        doAnswer(invocation -> {
            writes.add(transactions.inside());
            return null;
        }).when(semanticRepository).insertDimensionDraft(any());
        doAnswer(invocation -> {
            writes.add(transactions.inside());
            return null;
        }).when(semanticRepository).insertMetric(any());
        doAnswer(invocation -> {
            writes.add(transactions.inside());
            return null;
        }).when(semanticRepository).insertMetricDraft(any());

        BiSemanticApplicationService.DimensionCreation dimension = service.createDimension(
                context(), dimensionCreate());
        BiSemanticApplicationService.MetricCreation metric = service.createMetric(
                context(), metricCreate());

        assertThat(dimension.dimension().appId()).isEqualTo(1L);
        assertThat(dimension.dimension().createdBy()).isEqualTo(701L);
        assertThat(dimension.dimension().enabled()).isFalse();
        assertThat(dimension.draft().datasetVersionId()).isEqualTo(200L);
        assertThat(dimension.draft().analysisTimeZone()).isEqualTo("Asia/Hong_Kong");
        assertThat(metric.metric().appId()).isEqualTo(1L);
        assertThat(metric.draft().datasetVersionId()).isEqualTo(200L);
        assertThat(writes).containsExactly(true, true, true, true);
        assertThat(transactions.calls()).isEqualTo(2);
    }

    @Test
    void createRejectsCustomerBeforeAnyRepositoryAccess() {
        SecurityContext customer = new SecurityContext(
                context().tenantContext(), context().appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 99L, "Customer", null),
                Set.of(), Set.of(), List.of(), context().traceId());

        assertCode(() -> service.createDimension(customer, dimensionCreate()),
                "BI_CONTEXT_INVALID");
        verify(datasetRepository, never()).find(anyLong(), anyLong());
        verify(semanticRepository, never()).insertDimension(any());
    }

    @Test
    void invalidStableMetadataIsRejectedBeforeAnyRepositoryAccess() {
        assertBoundedSemanticFailure(() -> service.createDimension(
                context(), dimensionCreate("A".repeat(65), "When", null)));
        assertBoundedSemanticFailure(() -> service.createDimension(
                context(), dimensionCreate("WHEN", "N".repeat(121), null)));
        assertBoundedSemanticFailure(() -> service.createDimension(
                context(), dimensionCreate("WHEN", "When", "D".repeat(501))));
        assertBoundedSemanticFailure(() -> service.createMetric(
                context(), metricCreate("A".repeat(65), "Total", null)));
        assertBoundedSemanticFailure(() -> service.createMetric(
                context(), metricCreate("TOTAL", "N".repeat(121), null)));
        assertBoundedSemanticFailure(() -> service.createMetric(
                context(), metricCreate("TOTAL", "Total", "D".repeat(501))));
        assertBoundedSemanticFailure(() -> service.updateDimensionMetadata(
                context(), new BiSemanticApplicationService.UpdateMetadataCommand(
                        10L, "N".repeat(121), null, 0L)));
        assertBoundedSemanticFailure(() -> service.updateDimensionMetadata(
                context(), new BiSemanticApplicationService.UpdateMetadataCommand(
                        10L, "Dimension", "D".repeat(501), 0L)));
        assertBoundedSemanticFailure(() -> service.updateMetricMetadata(
                context(), new BiSemanticApplicationService.UpdateMetadataCommand(
                        11L, "N".repeat(121), null, 0L)));
        assertBoundedSemanticFailure(() -> service.updateMetricMetadata(
                context(), new BiSemanticApplicationService.UpdateMetadataCommand(
                        11L, "Metric", "D".repeat(501), 0L)));

        verifyNoInteractions(datasetRepository, semanticRepository);
        assertThat(ids.get()).isEqualTo(1000L);
    }

    @Test
    void metadataAndEnableDisableUseStableCasAndExactEnabledDatasetDependency() {
        stubCurrentDataset();
        BiDimension stable = dimensionStable(100L, false, 3L);
        BiDimensionVersion published = publishedDimension();
        when(semanticRepository.findDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.lockDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.findPinnedDimension(1L, 100L))
                .thenReturn(Optional.of(published));
        when(semanticRepository.updateDimensionMetadata(
                1L, 10L, "When", null, 701L, NOW, 3L)).thenReturn(true);
        when(semanticRepository.updateDimensionEnabled(
                1L, 10L, true, 701L, NOW, 3L)).thenReturn(true);
        when(semanticRepository.updateDimensionEnabled(
                1L, 10L, false, 701L, NOW, 3L)).thenReturn(true);

        service.updateDimensionMetadata(context(),
                new BiSemanticApplicationService.UpdateMetadataCommand(
                        10L, "When", null, 3L));
        service.enableDimension(context(), 10L, 3L);
        service.disableDimension(context(), 10L, 3L);

        verify(semanticRepository).updateDimensionMetadata(
                1L, 10L, "When", null, 701L, NOW, 3L);
        verify(semanticRepository).updateDimensionEnabled(
                1L, 10L, true, 701L, NOW, 3L);
        verify(semanticRepository).updateDimensionEnabled(
                1L, 10L, false, 701L, NOW, 3L);
    }

    @Test
    void createDraftLocksStableAndClonesItsExactPublishedPointer() {
        BiDimension stable = dimensionStable(100L, false, 4L);
        BiDimensionVersion published = publishedDimension();
        when(semanticRepository.lockDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.findPinnedDimension(1L, 100L))
                .thenReturn(Optional.of(published));

        BiDimensionVersion draft = service.createDimensionDraft(context(), 10L);

        assertThat(draft.revisionNo()).isEqualTo(2);
        assertThat(draft.validation()).isNull();
        assertThat(draft.datasetVersionId()).isEqualTo(200L);
        verify(semanticRepository).insertDimensionDraft(draft);
        verify(semanticRepository, never()).findCurrentPublishedDimension(anyLong(), anyLong());
    }

    @Test
    void createDraftReusesExistingSemanticDraftsAndOtherPersistenceFailuresAreBounded() {
        BiDimensionVersion dimensionDraft = dimensionDraft();
        BiMetricVersion metricDraft = metricDraft();
        when(semanticRepository.lockDimension(1L, 10L))
                .thenReturn(Optional.of(dimensionStable(101L, false, 4L)));
        when(semanticRepository.lockMetric(1L, 11L))
                .thenReturn(Optional.of(metricStable(111L, false, 4L)));
        when(semanticRepository.findDimensionDraftAggregate(1L, 10L))
                .thenReturn(Optional.of(dimensionDraft));
        when(semanticRepository.findMetricDraftAggregate(1L, 11L))
                .thenReturn(Optional.of(metricDraft));

        assertThat(service.createDimensionDraft(context(), 10L)).isSameAs(dimensionDraft);
        assertThat(service.createMetricDraft(context(), 11L)).isSameAs(metricDraft);
        verify(semanticRepository).lockDimension(1L, 10L);
        verify(semanticRepository).lockMetric(1L, 11L);
        verify(semanticRepository, never()).insertDimensionDraft(any());
        verify(semanticRepository, never()).insertMetricDraft(any());

        when(semanticRepository.findMetric(1L, 11L))
                .thenThrow(new DataAccessResourceFailureException(
                        "jdbc:postgresql://user:password@secret/bi"));
        assertThatThrownBy(() -> service.disableMetric(context(), 11L, 0L))
                .isInstanceOfSatisfying(BiRuntimeException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_PERSISTENCE_UNAVAILABLE");
                    assertThat(error.getMessage()).doesNotContain("password", "jdbc", "secret");
                });
    }

    @Test
    void draftUpdateRepinsCurrentDatasetAndClearsPriorValidation() {
        stubCurrentDataset();
        BiDimensionVersion current = validated(dimensionDraft());
        when(semanticRepository.findPinnedDimension(1L, 101L))
                .thenReturn(Optional.of(current));
        when(semanticRepository.lockDimensionDraftAggregate(1L, 101L))
                .thenReturn(Optional.of(current));
        when(semanticRepository.replaceDimensionDraft(any(), anyLong())).thenReturn(true);

        BiDimensionVersion updated = service.updateDimensionDraft(
                context(), new BiSemanticApplicationService.UpdateDimensionDraftCommand(
                        101L, current.versionNo(), "value", DimensionValueType.DATETIME,
                        DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH), "Asia/Hong_Kong",
                        TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                        null, "yyyy-MM", "DESC"));

        assertThat(updated.datasetVersionId()).isEqualTo(200L);
        assertThat(updated.validation()).isNull();
        assertThat(updated.analysisTimeZone()).isEqualTo("Asia/Hong_Kong");
        verify(semanticRepository).replaceDimensionDraft(updated, current.versionNo());
    }

    @Test
    void validationPersistsBothValidAndInvalidResultsByCas() {
        stubCurrentDataset();
        BiDimensionVersion validDraft = dimensionDraft();
        when(semanticRepository.findPinnedDimension(1L, 101L))
                .thenReturn(Optional.of(validDraft));
        when(semanticRepository.lockDimension(1L, 10L))
                .thenReturn(Optional.of(dimensionStable(null, false, 0L)));
        when(semanticRepository.lockDimensionDraftAggregate(1L, 101L))
                .thenReturn(Optional.of(validDraft));
        when(semanticRepository.saveDimensionValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong())).thenReturn(true);

        BiValidationResult valid = service.validateDimension(
                context(), 101L, validDraft.versionNo());
        assertThat(valid.valid()).isTrue();
        verify(metrics).recordValidation(
                BiResourceType.DIMENSION, BiMetrics.ValidationOutcome.VALID);

        BiDatasetVersion wrongTypeDataset = publishedDataset(
                "[{\"name\":\"value\",\"type\":\"string\"}]");
        BiDataset wrongStable = datasetStable(wrongTypeDataset);
        when(datasetRepository.find(1L, 20L)).thenReturn(Optional.of(wrongStable));
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(wrongStable));
        when(datasetRepository.findPinnedAggregate(1L, wrongTypeDataset.versionId()))
                .thenReturn(Optional.of(wrongTypeDataset));
        when(semanticRepository.saveDimensionValidation(anyLong(), anyLong(), any(), eq(701L), any(), anyLong())).thenReturn(true);

        BiValidationResult invalid = service.validateDimension(
                context(), 101L, validDraft.versionNo());
        assertThat(invalid.valid()).isFalse();
        verify(metrics).recordValidation(
                BiResourceType.DIMENSION, BiMetrics.ValidationOutcome.INVALID);
    }

    @Test
    void publishLocksDatasetStableSemanticStableThenDraftAndReturnsFreshReload() {
        BiDimensionVersion draft = validated(dimensionDraft());
        BiDimension stable = dimensionStable(null, false, 0L);
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset dataset = datasetStable(datasetVersion);
        BiDimensionVersion expectedPublished = draft.publish(701L, NOW);
        BiDimensionVersion persisted = copyVersionNo(expectedPublished, draft.versionNo() + 1L);
        when(semanticRepository.findPinnedDimension(1L, draft.versionId()))
                .thenReturn(Optional.of(draft), Optional.of(persisted));
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(dataset));
        when(datasetRepository.findPinnedAggregate(1L, datasetVersion.versionId()))
                .thenReturn(Optional.of(datasetVersion));
        when(semanticRepository.lockDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.lockDimensionDraftAggregate(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        when(semanticRepository.publishDimension(
                1L, 10L, expectedPublished, null, 0L)).thenReturn(true);

        BiDimensionVersion result = service.publishDimension(
                context(), draft.versionId(), draft.versionNo());

        assertThat(result).isEqualTo(persisted);
        assertThat(result.versionNo()).isEqualTo(draft.versionNo() + 1L);
        verify(metrics).recordPublish(
                BiResourceType.DIMENSION, BiMetrics.PublishOutcome.SUCCESS);
        InOrder order = inOrder(datasetRepository, semanticRepository);
        order.verify(datasetRepository).lock(1L, 20L);
        order.verify(semanticRepository).lockDimension(1L, 10L);
        order.verify(semanticRepository).lockDimensionDraftAggregate(1L, draft.versionId());
        order.verify(semanticRepository).publishDimension(
                1L, 10L, expectedPublished, null, 0L);
    }

    @Test
    void publishDimensionRejectsStaleExpectedStableVersionBeforeRepositoryPublish() {
        BiDimensionVersion draft = validated(dimensionDraft());
        BiDimension stable = dimensionStable(null, false, 4L);
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset dataset = datasetStable(datasetVersion);
        when(semanticRepository.findPinnedDimension(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(dataset));
        when(datasetRepository.findPinnedAggregate(1L, datasetVersion.versionId()))
                .thenReturn(Optional.of(datasetVersion));
        when(semanticRepository.lockDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.lockDimensionDraftAggregate(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));

        assertCode(() -> service.publishDimension(
                context(), draft.versionId(), draft.versionNo(), 3L),
                "BI_VERSION_CONFLICT");

        verify(semanticRepository, never()).publishDimension(
                anyLong(), anyLong(), any(), any(), anyLong());
    }

    @Test
    void publishRejectsMovedDatasetPointerAndRollsBackLateRepositoryConflict() {
        BiDimensionVersion draft = validated(dimensionDraft());
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset moved = new BiDataset(
                20L, 1L, "DATA", "Data", null, 999L, true,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
        when(semanticRepository.findPinnedDimension(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(moved));
        when(datasetRepository.findPinnedAggregate(1L, datasetVersion.versionId()))
                .thenReturn(Optional.of(datasetVersion));

        assertCode(() -> service.publishDimension(
                context(), draft.versionId(), draft.versionNo()),
                "BI_SEMANTIC_DATASET_CHANGED");

        BiDataset dataset = datasetStable(datasetVersion);
        BiDimension stable = dimensionStable(null, false, 0L);
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(dataset));
        when(semanticRepository.lockDimension(1L, 10L)).thenReturn(Optional.of(stable));
        when(semanticRepository.lockDimensionDraftAggregate(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        when(semanticRepository.publishDimension(
                anyLong(), anyLong(), any(), any(), anyLong()))
                .thenThrow(new BiRepositoryConflictException(
                        "Dimension", 10L, "promote validated draft"));

        assertCode(() -> service.publishDimension(
                context(), draft.versionId(), draft.versionNo()),
                "BI_VERSION_CONFLICT");
        assertThat(transactions.rollbacks()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void staleCrossAppNotFoundConflictAndDiscardOnlyDraftAreBounded() {
        when(semanticRepository.findPinnedMetric(1L, 999L)).thenReturn(Optional.empty());
        assertCode(() -> service.validateMetric(context(), 999L, 0L),
                "BI_RESOURCE_NOT_FOUND");

        BiMetricVersion draft = metricDraft();
        when(semanticRepository.findPinnedMetric(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        assertCode(() -> service.validateMetric(context(), draft.versionId(), 99L),
                "BI_VERSION_CONFLICT");

        when(semanticRepository.lockMetricDraftAggregate(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        when(semanticRepository.discardMetricDraft(1L, draft.versionId(), draft.versionNo()))
                .thenReturn(true);
        service.discardMetricDraft(context(), draft.versionId(), draft.versionNo());
        verify(semanticRepository).discardMetricDraft(
                1L, draft.versionId(), draft.versionNo());
    }

    private void stubCurrentDataset() {
        BiDatasetVersion version = publishedDataset();
        BiDataset stable = datasetStable(version);
        when(datasetRepository.find(1L, 20L)).thenReturn(Optional.of(stable));
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(stable));
        when(datasetRepository.findCurrentPublishedAggregate(1L, 20L))
                .thenReturn(Optional.of(version));
        when(datasetRepository.findPinnedAggregate(1L, version.versionId()))
                .thenReturn(Optional.of(version));
    }

    private static BiSemanticApplicationService.CreateDimensionCommand dimensionCreate() {
        return dimensionCreate("WHEN", "When", null);
    }

    private static BiSemanticApplicationService.CreateDimensionCommand dimensionCreate(
            String code,
            String name,
            String description
    ) {
        return new BiSemanticApplicationService.CreateDimensionCommand(
                code, name, description, 20L, "value", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME, List.of(TimeGranularity.DAY), "Asia/Hong_Kong",
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                null, "yyyy-MM-dd", "ASC");
    }

    private static BiSemanticApplicationService.CreateMetricCommand metricCreate() {
        return metricCreate("TOTAL", "Total", null);
    }

    private static BiSemanticApplicationService.CreateMetricCommand metricCreate(
            String code,
            String name,
            String description
    ) {
        return new BiSemanticApplicationService.CreateMetricCommand(
                code, name, description, 20L, "value", MetricAggregation.SUM,
                DimensionValueType.INTEGER, "#,##0", "HKD", MetricEmptyValuePolicy.ZERO);
    }

    private static BiDimensionVersion dimensionDraft() {
        return BiDimensionVersion.draft(
                101L, 1L, 10L, 1, 20L, 200L, "value",
                DimensionValueType.DATETIME, DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY), "Asia/Hong_Kong", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "ASC",
                701L, NOW.minusSeconds(30));
    }

    private static BiMetricVersion metricDraft() {
        return BiMetricVersion.draft(
                111L, 1L, 11L, 1, 20L, 200L, "value", MetricAggregation.SUM,
                DimensionValueType.INTEGER, "#,##0", "HKD", MetricEmptyValuePolicy.ZERO,
                701L, NOW.minusSeconds(30));
    }

    private static BiDimensionVersion validated(BiDimensionVersion draft) {
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.minusSeconds(10)), 7L, NOW.minusSeconds(10));
    }

    private static BiDimensionVersion publishedDimension() {
        return validated(dimensionDraft()).publish(701L, NOW.minusSeconds(1));
    }

    private static BiDimensionVersion copyVersionNo(
            BiDimensionVersion source,
            long versionNo
    ) {
        return new BiDimensionVersion(
                source.versionId(), source.appId(), source.dimensionId(), source.revisionNo(),
                source.status(), source.datasetId(), source.datasetVersionId(),
                source.sourceColumn(), source.valueType(), source.semanticType(),
                source.timeGranularities(), source.analysisTimeZone(),
                source.temporalSemantics(), source.allowedFilterOperators(),
                source.nullLabel(), source.displayFormat(), source.defaultSort(),
                source.contentDigest(), source.validation(), source.audit(), versionNo);
    }

    private static BiDimension dimensionStable(
            Long currentVersionId,
            boolean enabled,
            long versionNo
    ) {
        return new BiDimension(
                10L, 1L, 20L, "WHEN", "When", null, currentVersionId, enabled,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(1), versionNo);
    }

    private static BiMetric metricStable(
            Long currentVersionId,
            boolean enabled,
            long versionNo
    ) {
        return new BiMetric(
                11L, 1L, 20L, "TOTAL", "Total", null, currentVersionId, enabled,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(1), versionNo);
    }

    private static BiDataset datasetStable(BiDatasetVersion version) {
        return new BiDataset(
                20L, 1L, "DATA", "Data", null, version.versionId(), true,
                701L, 701L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
    }

    private static BiDatasetVersion publishedDataset() {
        return publishedDataset("[{\"name\":\"value\",\"type\":\"datetime\"}]");
    }

    private static BiDatasetVersion publishedDataset(String outputSchema) {
        BiPublishedQuery query = new BiPublishedQuery(21L, "semantic_query", 22L, 1, "a".repeat(64), 31L, 32L, "b".repeat(64), "{\"type\":\"object\",\"properties\":{}}", outputSchema, 1000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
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

    private static void assertBoundedSemanticFailure(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("varchar")
                .hasMessageNotContaining("constraint")
                .hasMessageNotContaining("SQL")
                .hasMessageNotContaining("jdbc");
    }

    private static final class RecordingTransactions implements TransactionOperations {
        private boolean inside;
        private int calls;
        private int rollbacks;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            calls++;
            inside = true;
            try {
                return action.doInTransaction(mock(TransactionStatus.class));
            } catch (RuntimeException exception) {
                rollbacks++;
                throw exception;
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

        int rollbacks() {
            return rollbacks;
        }
    }
}
