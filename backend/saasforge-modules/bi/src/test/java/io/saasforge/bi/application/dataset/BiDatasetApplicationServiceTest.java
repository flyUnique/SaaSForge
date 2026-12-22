package io.saasforge.bi.application.dataset;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiDatasetApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-11T09:00:00Z");
    private static final String STAMP = "f".repeat(64);
    private final BiDatasetRepository repository = mock(BiDatasetRepository.class);
    private final BiDatasetQueryPort queryPort = mock(BiDatasetQueryPort.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final AtomicLong ids = new AtomicLong(100L);
    private BiDatasetSchemaContract schemaContract;
    private BiDatasetApplicationService service;

    @BeforeEach
    void setUp() {
        // Publication now takes the stable row lock before the draft row lock.
        org.mockito.Mockito.doAnswer(i -> repository.find(1L, 10L)
                .or(() -> Optional.of(stable(null, false, 0L)))).when(repository).lock(1L, 10L);
        schemaContract = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
        service = new BiDatasetApplicationService(
                repository, queryPort,
                new BiDatasetValidator(schemaContract, Clock.fixed(NOW, ZoneOffset.UTC)),
                schemaContract,
                Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet, transactions,
        metrics);
    }

    @Test
    void trustedContextIsOnlyAppAndActorSourceAndCreateIsAtomic() {
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        List<Boolean> writesInsideTransaction = new ArrayList<>();
        doAnswer(invocation -> {
            writesInsideTransaction.add(transactions.inside());
            return null;
        }).when(repository).insert(any());
        doAnswer(invocation -> {
            writesInsideTransaction.add(transactions.inside());
            return null;
        }).when(repository).insertDraftAggregate(any());

        BiDatasetApplicationService.DatasetCreation created = service.create(
                context(), new BiDatasetApplicationService.CreateDatasetCommand(
                        "SALES", "Sales", null, query().queryVersionId(),
                        validBindings(), 100, 10, 180));

        assertThat(created.dataset().appId()).isEqualTo(context().appId());
        assertThat(created.dataset().createdBy()).isEqualTo(
                context().actor().actorId());
        assertThat(created.dataset().enabled()).isFalse();
        assertThat(created.draft().appId()).isEqualTo(context().appId());
        assertThat(created.draft().audit().createdBy()).isEqualTo(701L);
        assertThat(writesInsideTransaction).containsExactly(true, true);
        assertThat(transactions.calls()).isOne();
    }

    @Test
    void createRollsBackStableWhenDraftInsertFails() {
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        AtomicBoolean stablePersisted = new AtomicBoolean();
        doAnswer(invocation -> {
            stablePersisted.set(true);
            return null;
        }).when(repository).insert(any());
        doThrow(new DataIntegrityViolationException("draft insert failed"))
                .when(repository).insertDraftAggregate(any());
        transactions.onRollback = () -> stablePersisted.set(false);

        assertCode(() -> service.create(
                context(), new BiDatasetApplicationService.CreateDatasetCommand(
                        "SALES", "Sales", null, query().queryVersionId(),
                        validBindings(), 100, 10, 180)), "BI_VERSION_CONFLICT");

        assertThat(stablePersisted).isFalse();
        assertThat(transactions.rollbacks()).isOne();
    }

    @Test
    void createRejectsUntrustedPrincipalWithoutRepositoryOrCatalogAccess() {
        SecurityContext customer = new SecurityContext(
                context().tenantContext(), context().appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 99L, "Customer", null),
                Set.of(), Set.of(), List.of(), context().traceId());

        assertCode(() -> service.create(customer,
                new BiDatasetApplicationService.CreateDatasetCommand(
                        "SALES", "Sales", null, 22L, validBindings(), 100, 10, 180)),
                "BI_CONTEXT_INVALID");
        verify(repository, never()).insert(any());
        verify(queryPort, never()).listCatalog(any());
    }

    @Test
    void cloneUsesCurrentPublishedSnapshotAndMapsOneDraftConflict() {
        BiDataset stable = stable(101L, false, 3L);
        BiDatasetVersion current = validatedDraft().publish(701L, NOW.minusSeconds(1));
        when(repository.lock(1L, 10L)).thenReturn(Optional.of(stable));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(current));

        BiDatasetVersion clone = service.createDraft(context(), 10L);

        assertThat(clone.exchangeQueryVersionId()).isEqualTo(current.exchangeQueryVersionId());
        assertThat(clone.revisionNo()).isEqualTo(2);
        assertThat(clone.validation()).isNull();
        verify(repository).insertDraftAggregate(clone);
        verify(repository, never()).findCurrentPublishedAggregate(any(), any());
    }

    @Test
    void createDraftReusesExistingDraftInsteadOfSurfacingDuplicateDraftErrors() {
        BiDatasetVersion existing = validatedDraft();
        org.mockito.Mockito.doReturn(Optional.of(stable(101L, false, 3L))).when(repository).lock(1L, 10L);
        when(repository.findDraftAggregate(1L, 10L)).thenReturn(Optional.of(existing));

        BiDatasetVersion reused = service.createDraft(context(), 10L);

        assertThat(reused).isSameAs(existing);
        verify(repository).lock(1L, 10L);
        verify(repository, never()).insertDraftAggregate(any());
    }

    @Test
    void createDraftMapsUniqueRaceWithoutExistingDraftToConflict() {
        BiDataset stable = stable(101L, false, 3L);
        when(repository.findDraftAggregate(1L, 10L)).thenReturn(Optional.empty());
        when(repository.lock(1L, 10L)).thenReturn(Optional.of(stable));
        when(repository.findPinnedAggregate(1L, 101L))
                .thenReturn(Optional.of(validatedDraft().publish(701L, NOW.minusSeconds(1))));

        doThrow(new DataIntegrityViolationException("unique draft"))
                .when(repository).insertDraftAggregate(any());

        assertCode(() -> service.createDraft(context(), 10L), "BI_VERSION_CONFLICT");
    }

    @Test
    void cloneFailsClosedWhenTheLockedStablePointerIsMissingOrNoLongerPublished() {
        when(repository.lock(1L, 10L)).thenReturn(
                Optional.of(stable(null, false, 3L)),
                Optional.of(stable(101L, false, 3L)));
        BiDatasetVersion archived = validatedDraft().publish(
                701L, NOW.minusSeconds(2)).archive(7L, NOW.minusSeconds(1));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(archived));

        assertCode(() -> service.createDraft(context(), 10L), "BI_NO_PUBLISHED_VERSION");
        assertCode(() -> service.createDraft(context(), 10L), "BI_NO_PUBLISHED_VERSION");

        verify(repository, never()).insertDraftAggregate(any());
    }

    @Test
    void metadataAndEnableDisableUseStableCasAndFreshStamp() {
        BiDataset stable = stable(101L, false, 3L);
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable));
        when(repository.findCurrentPublishedAggregate(1L, 10L))
                .thenReturn(Optional.of(validatedDraft().publish(701L, NOW.minusSeconds(1))));
        when(queryPort.resolveExecutionStamp(context(), 22L))
                .thenReturn(new BiDatasetExecutionStamp(STAMP));
        when(repository.updateDatasetMetadata(
                1L, 10L, "Renamed", "Description", 701L, NOW, 3L)).thenReturn(true);
        when(repository.updateDatasetEnabled(
                1L, 10L, true, 701L, NOW, 3L)).thenReturn(true);
        when(repository.updateDatasetEnabled(
                1L, 10L, false, 701L, NOW, 3L)).thenReturn(true);

        service.updateMetadata(context(), new BiDatasetApplicationService.UpdateMetadataCommand(
                10L, "Renamed", "Description", 3L));
        service.enable(context(), 10L, 3L);
        service.disable(context(), 10L, 3L);

        verify(queryPort).resolveExecutionStamp(context(), 22L);
        verify(repository).updateDatasetEnabled(1L, 10L, true, 701L, NOW, 3L);
        verify(repository).updateDatasetEnabled(1L, 10L, false, 701L, NOW, 3L);
    }

    @Test
    void enableRejectsNullStampBeforeStableCas() {
        BiDataset stable = stable(101L, false, 3L);
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable));
        when(repository.findCurrentPublishedAggregate(1L, 10L))
                .thenReturn(Optional.of(validatedDraft().publish(701L, NOW.minusSeconds(1))));
        when(queryPort.resolveExecutionStamp(context(), 22L)).thenReturn(null);

        assertCode(() -> service.enable(context(), 10L, 3L), "BI_DEPENDENCY_CHANGED");

        verify(repository, never()).updateDatasetEnabled(
                any(), any(), eq(true), any(), any(), anyLong());
    }

    @Test
    void editLocksDraftCopiesCurrentCatalogAndClearsValidation() {
        BiDatasetVersion current = validatedDraft();
        when(queryPort.listCatalog(context())).thenReturn(List.of(changedQuery()));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(current));
        when(repository.replaceDraftAggregate(any(), eq(current.versionNo()))).thenReturn(true);

        BiDatasetVersion updated = service.updateDraft(
                context(), new BiDatasetApplicationService.UpdateDraftCommand(
                        101L, current.versionNo(), changedQuery().queryVersionId(),
                        validBindings(), 50, 5, 60));

        assertThat(updated.exchangeQueryVersionId()).isEqualTo(changedQuery().queryVersionId());
        assertThat(updated.exchangeQueryDigest()).isEqualTo(changedQuery().queryVersionDigest());
        assertThat(updated.parameterSchemaSnapshot())
                .isEqualTo(changedQuery().parameterSchemaSnapshot());
        assertThat(updated.validation()).isNull();
        assertThat(updated.contentDigest()).isNotEqualTo(current.contentDigest());
    }

    @Test
    void validationPersistsValidOrInvalidResultUsingLockedOptimisticVersion() {
        BiDatasetVersion draft = publishedDraft();
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.saveValidation(eq(1L), eq(101L), any(), eq(701L), eq(NOW), eq(draft.versionNo()))).thenReturn(true);

        BiValidationResult result = service.validate(context(), 101L, draft.versionNo());

        assertThat(result.valid()).isTrue();
        assertThat(result.validatedDigest()).isEqualTo(draft.contentDigest());
        verify(repository).saveValidation(1L, 101L, result, 701L, NOW, draft.versionNo());
        verify(metrics).recordValidation(
                io.saasforge.bi.domain.version.BiResourceType.DATASET,
                BiMetrics.ValidationOutcome.VALID);
    }

    @Test
    void previewResolvesViewerValuesThenStampBeforeExecuteAndNeverPersists() {
        List<String> order = new ArrayList<>();
        BiDatasetVersion draft = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(queryPort.resolveExecutionStamp(context(), 22L)).thenAnswer(invocation -> {
            order.add("stamp");
            return new BiDatasetExecutionStamp(STAMP);
        });
        when(queryPort.execute(eq(context()), any(), any())).thenAnswer(invocation -> {
            order.add("execute");
            return new BiDatasetQueryResult(List.of(), List.of(), NOW);
        });

        service.preview(context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                101L, Map.of("region_filter",
                        new BiScalar(BiScalarType.STRING, "HK"))));

        assertThat(order).containsExactly("stamp", "execute");
        org.mockito.ArgumentCaptor<BiDatasetQueryRequest> request =
                org.mockito.ArgumentCaptor.forClass(BiDatasetQueryRequest.class);
        verify(queryPort).execute(eq(context()), request.capture(), any());
        assertThat(request.getValue().parameters()).containsKeys("from", "region");
        verify(repository, never()).replaceDraftAggregate(any(), anyLong());
        verify(repository, never()).saveValidation(any(), any(), any(), eq(701L), any(), anyLong());
    }

    @Test
    void previewMissingRequiredViewerInputFailsBeforeStamp() {
        BiPublishedQuery requiredQuery = queryRequiringRegion();
        BiDatasetVersion required = BiDatasetVersion.draft(
                101L, 1L, 10L, 1, requiredQuery, List.of(
                        fixedFrom(), DatasetParameterBinding.viewerFilter(
                                "region", "region_filter", true, null)),
                100, 10, 180, 701L, NOW.minusSeconds(3));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(required));
        when(queryPort.listCatalog(context())).thenReturn(List.of(requiredQuery));

        assertCode(() -> service.preview(context(),
                new BiDatasetApplicationService.PreviewDatasetCommand(101L, Map.of())),
                "BI_DATASET_PARAMETER_MISSING");
        verify(queryPort, never()).resolveExecutionStamp(any(), any());
        verify(queryPort, never()).execute(any(), any(), any());
    }

    @Test
    void previewRejectsNullWrongTypeAndUnknownViewerValuesBeforeStamp() {
        BiDatasetVersion draft = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));

        for (Map<String, BiScalar> values : List.of(
                Map.of("region_filter", new BiScalar(BiScalarType.NULL, null)),
                Map.of("region_filter", new BiScalar(BiScalarType.INTEGER, 7L)),
                Map.of("unknown", new BiScalar(BiScalarType.STRING, "HK")))) {
            assertCode(() -> service.preview(context(),
                    new BiDatasetApplicationService.PreviewDatasetCommand(101L, values)),
                    "BI_FILTER_INVALID");
        }

        BiDatasetVersion nullDefault = BiDatasetVersion.draft(
                101L, 1L, 10L, 1, query(), List.of(
                        fixedFrom(), DatasetParameterBinding.viewerFilter(
                                "region", "region_filter", false,
                                new BiScalar(BiScalarType.NULL, null))),
                100, 10, 180, 701L, NOW.minusSeconds(3));
        when(repository.findPinnedAggregate(1L, 101L))
                .thenReturn(Optional.of(nullDefault));
        assertCode(() -> service.preview(context(),
                new BiDatasetApplicationService.PreviewDatasetCommand(101L, Map.of())),
                "BI_FILTER_INVALID");

        Map<String, BiScalar> rawNull = new LinkedHashMap<>();
        rawNull.put("region_filter", null);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        assertCode(() -> service.preview(context(),
                new BiDatasetApplicationService.PreviewDatasetCommand(101L, rawNull)),
                "BI_FILTER_INVALID");

        verify(queryPort, never()).resolveExecutionStamp(any(), any());
        verify(queryPort, never()).execute(any(), any(), any());
    }

    @Test
    void previewForwardsOnlyAValueMatchingTheDeclaredParameterType() {
        BiDatasetVersion draft = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(queryPort.resolveExecutionStamp(context(), 22L))
                .thenReturn(new BiDatasetExecutionStamp(STAMP));
        when(queryPort.execute(eq(context()), any(), any()))
                .thenReturn(new BiDatasetQueryResult(List.of(), List.of(), NOW));

        service.preview(context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                101L, Map.of("region_filter", new BiScalar(BiScalarType.STRING, "HK"))));

        org.mockito.ArgumentCaptor<BiDatasetQueryRequest> request =
                org.mockito.ArgumentCaptor.forClass(BiDatasetQueryRequest.class);
        verify(queryPort).execute(eq(context()), request.capture(), any());
        assertThat(request.getValue().parameters().get("region"))
                .isEqualTo(new BiScalar(BiScalarType.STRING, "HK"));
    }

    @Test
    void previewSeparatesDependencyResolutionFromBoundedExecutionFailure() {
        BiDatasetVersion draft = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(queryPort.resolveExecutionStamp(context(), 22L))
                .thenReturn(new BiDatasetExecutionStamp(STAMP));
        when(queryPort.execute(eq(context()), any(), any()))
                .thenThrow(new IllegalStateException("jdbc:postgresql://secret/query failed"));

        assertThatThrownBy(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of("region_filter",
                                new BiScalar(BiScalarType.STRING, "HK")))))
                .isInstanceOfSatisfying(BiRuntimeException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_PREVIEW_UNAVAILABLE");
                    assertThat(error.getMessage()).doesNotContain("jdbc", "secret");
                });

        when(queryPort.execute(eq(context()), any(), any())).thenReturn(null);
        assertCode(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of("region_filter",
                                new BiScalar(BiScalarType.STRING, "HK")))),
                "BI_PREVIEW_UNAVAILABLE");

        when(queryPort.resolveExecutionStamp(context(), 22L))
                .thenThrow(new IllegalStateException("revoked secret grant"));
        assertCode(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of("region_filter",
                                new BiScalar(BiScalarType.STRING, "HK")))),
                "BI_DEPENDENCY_CHANGED");
    }

    @Test
    void previewTreatsMissingExecutionStampAsDependencyDriftWithoutExecuting() {
        BiDatasetVersion draft = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(queryPort.resolveExecutionStamp(context(), 22L)).thenReturn(null);

        assertCode(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of("region_filter",
                                new BiScalar(BiScalarType.STRING, "HK")))),
                "BI_DEPENDENCY_CHANGED");

        verify(queryPort, never()).execute(any(), any(), any());
    }

    @Test
    void publishFetchesCatalogBeforeTransactionReloadsLockedDraftAndUsesStablePointer() {
        List<String> order = new ArrayList<>();
        BiDatasetVersion draft = validatedDraft();
        BiDataset stable = stable(55L, false, 3L);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenAnswer(invocation -> {
            order.add("catalog");
            return List.of(query());
        });
        transactions.before = () -> order.add("transaction");
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable));
        when(repository.publish(eq(1L), eq(10L), any(), eq(55L), eq(3L)))
                .thenReturn(true);
        BiDatasetVersion persisted = new BiDatasetVersion(
                draft.versionId(), draft.appId(), draft.datasetId(), draft.revisionNo(),
                BiVersionStatus.PUBLISHED, draft.exchangeQueryId(),
                draft.exchangeQueryVersionId(), draft.exchangeQueryDigest(),
                draft.exchangeDataSourceId(), draft.exchangeDataSourceVersionId(),
                draft.exchangeDataSourceDigest(), draft.parameterSchemaSnapshot(),
                draft.outputSchemaSnapshot(), draft.parameterBindings(),
                draft.dataScopeResourceCode(), draft.dataScopeEnforcement(),
                draft.querySecurityScopeContractDigest(), draft.maxRows(),
                draft.queryTimeoutSeconds(), draft.cacheTtlSeconds(), draft.contentDigest(),
                draft.validation(), new io.saasforge.bi.domain.version.BiVersionAudit(
                        draft.audit().createdBy(), 701L, draft.audit().createdAt(), NOW, NOW,
                        io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 701L),
                draft.versionNo() + 1);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(
                Optional.of(draft), Optional.of(persisted));

        BiDatasetVersion published = service.publish(
                context(), 101L, draft.versionNo());

        assertThat(order).containsExactly("catalog", "transaction");
        assertThat(published).isEqualTo(persisted);
        assertThat(published.versionNo()).isEqualTo(draft.versionNo() + 1);
        verify(repository).publish(eq(1L), eq(10L), any(), eq(55L), eq(3L));
        verify(metrics).recordPublish(
                io.saasforge.bi.domain.version.BiResourceType.DATASET,
                BiMetrics.PublishOutcome.SUCCESS);
    }

    @Test
    void publishRejectsStaleExpectedDatasetVersionBeforeRepositoryPublish() {
        BiDatasetVersion draft = validatedDraft();
        BiDataset stable = stable(null, false, 3L);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable));

        assertCode(() -> service.publish(context(), 101L, draft.versionNo(), 2L),
                "BI_VERSION_CONFLICT");

        verify(repository, never()).publish(any(), any(), any(), any(), anyLong());
    }

    @Test
    void publishRejectsDependencyDriftValidationAndRepositoryConflicts() {
        BiDatasetVersion draft = validatedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(changedQuery()));

        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_DEPENDENCY_CHANGED");
        verify(repository, never()).publish(any(), any(), any(), any(), anyLong());

        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        BiDatasetVersion unvalidated = publishedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(unvalidated));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(unvalidated));
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));
        assertCode(() -> service.publish(context(), 101L, unvalidated.versionNo()),
                "BI_CONFIGURATION_INVALID");

        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.publish(any(), any(), any(), any(), anyLong())).thenReturn(false);
        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");
        when(repository.publish(any(), any(), any(), any(), anyLong()))
                .thenThrow(new BiRepositoryConflictException("Dataset", 10L, "promote"));
        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");
    }

    @Test
    void publishRejectsLockedDriftRecomputedDigestAndInvalidValidation() {
        BiDatasetVersion snapshot = validatedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(snapshot));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));

        BiDatasetVersion drifted = validatedDraft(changedQuery());
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(drifted));
        assertCode(() -> service.publish(context(), 101L, snapshot.versionNo()),
                "BI_DEPENDENCY_CHANGED");

        BiDatasetVersion tampered = copyWithMaxRows(snapshot, 99);
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(tampered));
        assertCode(() -> service.publish(context(), 101L, snapshot.versionNo()),
                "BI_CONFIGURATION_INVALID");

        BiDatasetVersion draft = publishedDraft();
        BiDatasetVersion invalid = draft.withValidation(new BiValidationResult(
                false, draft.contentDigest(), List.of(new BiValidationIssue(
                        "BI_DATASET_SCHEMA_INVALID", "Dataset Schema is invalid", null)),
                NOW.minusSeconds(2)), 7L, NOW.minusSeconds(2));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(invalid));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(invalid));
        assertCode(() -> service.publish(context(), 101L, invalid.versionNo()),
                "BI_CONFIGURATION_INVALID");

        verify(repository, never()).publish(any(), any(), any(), any(), anyLong());
    }

    @Test
    void publishPersistenceConflictsEscapeTransactionForRollbackBeforeMapping() {
        BiDatasetVersion draft = validatedDraft();
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));
        when(repository.publish(any(), any(), any(), any(), anyLong())).thenReturn(false);

        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");

        when(repository.publish(any(), any(), any(), any(), anyLong()))
                .thenThrow(new BiRepositoryConflictException("Dataset", 10L, "promote"));
        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");

        assertThat(transactions.rollbacks()).isEqualTo(2);
    }

    @Test
    void publishRollsBackWhenPersistedPublishedReloadIsMissingOrMismatched() {
        BiDatasetVersion draft = validatedDraft();
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(
                Optional.of(draft), Optional.empty());
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));
        when(repository.publish(any(), any(), any(), any(), anyLong())).thenReturn(true);

        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");

        BiDatasetVersion wrong = validatedDraft().publish(701L, NOW);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(
                Optional.of(draft), Optional.of(new BiDatasetVersion(
                        wrong.versionId(), wrong.appId(), wrong.datasetId(), wrong.revisionNo(),
                        wrong.status(), wrong.exchangeQueryId(), wrong.exchangeQueryVersionId(),
                        wrong.exchangeQueryDigest(), wrong.exchangeDataSourceId(),
                        wrong.exchangeDataSourceVersionId(), wrong.exchangeDataSourceDigest(),
                        wrong.parameterSchemaSnapshot(), wrong.outputSchemaSnapshot(),
                        wrong.parameterBindings(), wrong.dataScopeResourceCode(),
                        wrong.dataScopeEnforcement(), wrong.querySecurityScopeContractDigest(),
                        99, wrong.queryTimeoutSeconds(), wrong.cacheTtlSeconds(),
                        wrong.contentDigest(), wrong.validation(), wrong.audit(),
                        wrong.versionNo() + 1)));
        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");

        BiDatasetVersion wrongAudit = new BiDatasetVersion(
                wrong.versionId(), wrong.appId(), wrong.datasetId(), wrong.revisionNo(),
                wrong.status(), wrong.exchangeQueryId(), wrong.exchangeQueryVersionId(),
                wrong.exchangeQueryDigest(), wrong.exchangeDataSourceId(),
                wrong.exchangeDataSourceVersionId(), wrong.exchangeDataSourceDigest(),
                wrong.parameterSchemaSnapshot(), wrong.outputSchemaSnapshot(),
                wrong.parameterBindings(), wrong.dataScopeResourceCode(),
                wrong.dataScopeEnforcement(), wrong.querySecurityScopeContractDigest(),
                wrong.maxRows(), wrong.queryTimeoutSeconds(), wrong.cacheTtlSeconds(),
                wrong.contentDigest(), wrong.validation(),
                new io.saasforge.bi.domain.version.BiVersionAudit(
                        wrong.audit().createdBy(), 999L, wrong.audit().createdAt(),
                        wrong.audit().updatedAt(), wrong.audit().publishedAt(),
                        io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 999L),
                wrong.versionNo() + 1);
        when(repository.findPinnedAggregate(1L, 101L)).thenReturn(
                Optional.of(draft), Optional.of(wrongAudit));
        assertCode(() -> service.publish(context(), 101L, draft.versionNo()),
                "BI_VERSION_CONFLICT");

        assertThat(transactions.rollbacks()).isEqualTo(3);
    }

    @Test
    void discardAcceptsOnlyExactDraftVersionAndMapsAllStableErrors() {
        BiDatasetVersion draft = publishedDraft();
        when(repository.lockDraftAggregate(1L, 101L)).thenReturn(Optional.of(draft));
        when(repository.discardDraft(1L, 101L, draft.versionNo())).thenReturn(true);

        service.discardDraft(context(), 101L, draft.versionNo());

        when(repository.lockDraftAggregate(1L, 999L)).thenReturn(Optional.empty());
        assertCode(() -> service.discardDraft(context(), 999L, 0L),
                "BI_RESOURCE_NOT_FOUND");
        assertCode(() -> service.discardDraft(context(), 101L, 99L),
                "BI_VERSION_CONFLICT");
    }

    @Test
    void publishedCatalogPreservesImmutableOrderAndRejectsDuplicateIdentityOrCode() {
        PublishedQueryCatalogService catalog = new PublishedQueryCatalogService(
                queryPort, schemaContract);
        when(queryPort.listCatalog(context())).thenReturn(List.of(query(), changedQuery()));

        List<BiPublishedQuery> listed = catalog.list(context());

        assertThat(listed).extracting(BiPublishedQuery::queryCode)
                .containsExactly("REPORTING_QUERY", "CHANGED_QUERY");
        assertThatThrownBy(() -> listed.add(query()))
                .isInstanceOf(UnsupportedOperationException.class);

        when(queryPort.listCatalog(context())).thenReturn(List.of(query(), query()));
        assertCode(() -> catalog.list(context()), "BI_QUERY_CATALOG_INVALID");
        BiPublishedQuery duplicateCode = new BiPublishedQuery(99L, query().queryCode(), 199L, 1, query().queryVersionDigest(), 299L, 399L, query().dataSourceVersionDigest(), query().parameterSchemaSnapshot(), query().outputSchemaSnapshot(), query().maxRows(), query().queryTimeoutSeconds(), query().dataScopeResourceCode(), query().dataScopeEnforcement(), query().securityScopeContractDigest());
        when(queryPort.listCatalog(context())).thenReturn(List.of(query(), duplicateCode));
        assertCode(() -> catalog.list(context()), "BI_QUERY_CATALOG_INVALID");

        BiPublishedQuery malformed = new BiPublishedQuery(98L, "MALFORMED", 198L, 1, query().queryVersionDigest(), 298L, 398L, query().dataSourceVersionDigest(), "{\"type\":\"object\",\"properties\":{},\"default\":{}}", "[{\"name\":\"at\",\"type\":\"time\"}]", query().maxRows(), query().queryTimeoutSeconds(), query().dataScopeResourceCode(), query().dataScopeEnforcement(), query().securityScopeContractDigest());
        when(queryPort.listCatalog(context())).thenReturn(List.of(malformed));
        assertCode(() -> catalog.list(context()), "BI_QUERY_CATALOG_INVALID");
    }

    @Test
    void everyLifecyclePersistenceFailureIsBoundedAndNeverLeaksRawDetails() {
        String raw = "select * from secret_schema.bi_dataset password=hunter2";
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException(raw);

        doThrow(failure).when(repository).insert(any());
        assertPersistenceUnavailable(() -> service.create(
                context(), new BiDatasetApplicationService.CreateDatasetCommand(
                        "SALES", "Sales", null, 22L, validBindings(), 100, 10, 180)));

        org.mockito.Mockito.reset(repository);
        when(repository.find(1L, 10L)).thenThrow(failure);
        assertPersistenceUnavailable(() -> service.updateMetadata(
                context(), new BiDatasetApplicationService.UpdateMetadataCommand(
                        10L, "Sales", null, 0L)));
        assertPersistenceUnavailable(() -> service.enable(context(), 10L, 0L));
        assertPersistenceUnavailable(() -> service.disable(context(), 10L, 0L));

        org.mockito.Mockito.reset(repository);
        when(repository.lock(1L, 10L)).thenThrow(failure);
        assertPersistenceUnavailable(() -> service.createDraft(context(), 10L));

        org.mockito.Mockito.reset(repository);
        when(repository.lockDraftAggregate(1L, 101L)).thenThrow(failure);
        assertPersistenceUnavailable(() -> service.updateDraft(
                context(), new BiDatasetApplicationService.UpdateDraftCommand(
                        101L, 0L, 22L, validBindings(), 100, 10, 180)));

        org.mockito.Mockito.reset(repository);
        when(repository.findPinnedAggregate(1L, 101L)).thenThrow(failure);
        assertPersistenceUnavailable(() -> service.validate(context(), 101L, 0L));
        assertPersistenceUnavailable(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of())));
        assertPersistenceUnavailable(() -> service.publish(context(), 101L, 0L));

        org.mockito.Mockito.reset(repository);
        when(repository.lockDraftAggregate(1L, 101L)).thenThrow(failure);
        assertPersistenceUnavailable(() -> service.discardDraft(context(), 101L, 0L));
    }

    @Test
    void rawRepositoryRuntimeFailuresAreBoundedForReturnAndVoidCalls() {
        String raw = "secret_schema malformed json password=hunter2";
        when(repository.findPinnedAggregate(1L, 101L))
                .thenThrow(new IllegalArgumentException(raw));

        assertPersistenceUnavailable(() -> service.preview(
                context(), new BiDatasetApplicationService.PreviewDatasetCommand(
                        101L, Map.of())));

        org.mockito.Mockito.reset(repository);
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        doThrow(new IllegalArgumentException(raw)).when(repository).insert(any());

        assertPersistenceUnavailable(() -> service.create(
                context(), new BiDatasetApplicationService.CreateDatasetCommand(
                        "SALES", "Sales", null, 22L, validBindings(), 100, 10, 180)));
    }

    @Test
    void rawTransactionCommitRuntimeFailureIsBoundedWithoutLeakingDetails() {
        String raw = "commit failed on secret_schema password=hunter2";
        TransactionOperations failingCommit = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                action.doInTransaction(mock(TransactionStatus.class));
                throw new IllegalArgumentException(raw);
            }
        };
        BiDatasetApplicationService unavailable = new BiDatasetApplicationService(
                repository, queryPort,
                new BiDatasetValidator(schemaContract, Clock.fixed(NOW, ZoneOffset.UTC)),
                schemaContract, Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet,
                failingCommit);
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));
        when(repository.updateDatasetEnabled(
                1L, 10L, false, 701L, NOW, 0L)).thenReturn(true);

        assertPersistenceUnavailable(() -> unavailable.disable(context(), 10L, 0L));
    }

    @Test
    void applicationDomainFailureInsideTransactionIsNotReclassifiedAsPersistence() {
        BiDatasetVersion draft = publishedDraft();
        when(queryPort.listCatalog(context())).thenReturn(List.of(query()));
        when(repository.lockDraftAggregate(1L, draft.versionId()))
                .thenReturn(Optional.of(draft));
        Instant backward = draft.audit().updatedAt().minusNanos(1);
        BiDatasetApplicationService backwardClock = new BiDatasetApplicationService(
                repository, queryPort,
                new BiDatasetValidator(schemaContract, Clock.fixed(backward, ZoneOffset.UTC)),
                schemaContract, Clock.fixed(backward, ZoneOffset.UTC), ids::incrementAndGet,
                transactions);

        assertThatThrownBy(() -> backwardClock.updateDraft(
                context(), new BiDatasetApplicationService.UpdateDraftCommand(
                        draft.versionId(), draft.versionNo(), 22L, validBindings(),
                        100, 10, 180)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("updatedAt");
    }

    @Test
    void transactionStartupFailureIsBoundedWithoutLeakingConnectionDetails() {
        TransactionOperations broken = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                throw new CannotCreateTransactionException(
                        "jdbc:postgresql://admin:password@secret-host/bi");
            }
        };
        BiDatasetApplicationService unavailable = new BiDatasetApplicationService(
                repository, queryPort,
                new BiDatasetValidator(schemaContract, Clock.fixed(NOW, ZoneOffset.UTC)),
                schemaContract, Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet, broken);
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));

        assertPersistenceUnavailable(() -> unavailable.disable(context(), 10L, 0L));
    }

    @Test
    void integrityFailuresOutsideCreateDraftUseBoundedConflictAtCallAndCommit() {
        String raw = "constraint secret_schema.uk_dataset violated";
        when(repository.find(1L, 10L)).thenReturn(Optional.of(stable(null, false, 0L)));
        when(repository.updateDatasetMetadata(
                1L, 10L, "Sales", null, 701L, NOW, 0L))
                .thenThrow(new DataIntegrityViolationException(raw));

        assertBoundedConflict(() -> service.updateMetadata(
                context(), new BiDatasetApplicationService.UpdateMetadataCommand(
                        10L, "Sales", null, 0L)), raw);

        TransactionOperations failingCommit = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                action.doInTransaction(mock(TransactionStatus.class));
                throw new DataIntegrityViolationException(raw);
            }
        };
        BiDatasetApplicationService commitFailure = new BiDatasetApplicationService(
                repository, queryPort,
                new BiDatasetValidator(schemaContract, Clock.fixed(NOW, ZoneOffset.UTC)),
                schemaContract, Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet,
                failingCommit);
        when(repository.updateDatasetEnabled(
                1L, 10L, false, 701L, NOW, 0L)).thenReturn(true);

        assertBoundedConflict(() -> commitFailure.disable(context(), 10L, 0L), raw);
    }

    private static void assertBoundedConflict(Runnable action, String raw) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BiRuntimeException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_VERSION_CONFLICT");
                    assertThat(error.getMessage()).doesNotContain(raw, "secret_schema");
                });
    }

    private static void assertPersistenceUnavailable(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BiRuntimeException.class, error -> {
                    assertThat(error.code()).isEqualTo("BI_PERSISTENCE_UNAVAILABLE");
                    assertThat(error.getMessage()).doesNotContain(
                            "select", "secret", "password", "jdbc");
                });
    }

    private static void assertCode(Runnable action, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(BiRuntimeException.class,
                        error -> assertThat(error.code()).isEqualTo(code));
    }

    private static BiDatasetVersion publishedDraft() {
        return BiDatasetVersion.draft(
                101L, 1L, 10L, 1, query(), validBindings(),
                100, 10, 180, 701L, NOW.minusSeconds(3));
    }

    private static BiDatasetVersion validatedDraft() {
        return validatedDraft(query());
    }

    private static BiDatasetVersion validatedDraft(BiPublishedQuery query) {
        BiDatasetVersion draft = publishedDraft(query);
        return draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW.minusSeconds(2)), 7L, NOW.minusSeconds(2));
    }

    private static BiDatasetVersion publishedDraft(BiPublishedQuery query) {
        return BiDatasetVersion.draft(
                101L, 1L, 10L, 1, query, validBindings(),
                100, 10, 180, 701L, NOW.minusSeconds(3));
    }

    private static BiDatasetVersion copyWithMaxRows(BiDatasetVersion source, int maxRows) {
        return new BiDatasetVersion(
                source.versionId(), source.appId(), source.datasetId(), source.revisionNo(),
                source.status(), source.exchangeQueryId(), source.exchangeQueryVersionId(),
                source.exchangeQueryDigest(), source.exchangeDataSourceId(),
                source.exchangeDataSourceVersionId(), source.exchangeDataSourceDigest(),
                source.parameterSchemaSnapshot(), source.outputSchemaSnapshot(),
                source.parameterBindings(), source.dataScopeResourceCode(),
                source.dataScopeEnforcement(), source.querySecurityScopeContractDigest(),
                maxRows, source.queryTimeoutSeconds(), source.cacheTtlSeconds(),
                source.contentDigest(), source.validation(), source.audit(), source.versionNo());
    }

    private static BiDataset stable(Long currentVersionId, boolean enabled, long versionNo) {
        return new BiDataset(
                10L, 1L, "SALES", "Sales", null, currentVersionId, enabled,
                701L, 701L, NOW.minusSeconds(10), NOW.minusSeconds(1), versionNo);
    }

    private static List<DatasetParameterBinding> validBindings() {
        return List.of(
                fixedFrom(),
                DatasetParameterBinding.viewerFilter(
                        "region", "region_filter", false,
                        new BiScalar(BiScalarType.STRING, "HK")));
    }

    private static DatasetParameterBinding fixedFrom() {
        return DatasetParameterBinding.fixed(
                "from", true,
                new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-01-01")));
    }

    private static BiPublishedQuery changedQuery() {
        BiPublishedQuery query = query();
        return new BiPublishedQuery(query.queryId(), "CHANGED_QUERY", 23L, 1, "d".repeat(64), query.dataSourceId(), 33L, "e".repeat(64), query.parameterSchemaSnapshot(), query.outputSchemaSnapshot(), query.maxRows(), query.queryTimeoutSeconds(), query.dataScopeResourceCode(), query.dataScopeEnforcement(), query.securityScopeContractDigest());
    }

    private static BiPublishedQuery queryRequiringRegion() {
        BiPublishedQuery query = query();
        return new BiPublishedQuery(query.queryId(), query.queryCode(), query.queryVersionId(), 1, query.queryVersionDigest(), query.dataSourceId(), query.dataSourceVersionId(), query.dataSourceVersionDigest(), "{\"type\":\"object\",\"properties\":{"
                        + "\"from\":{\"type\":\"string\",\"format\":\"date\"},"
                        + "\"region\":{\"type\":\"string\"}},"
                        + "\"required\":[\"from\",\"region\"]}", query.outputSchemaSnapshot(), query.maxRows(), query.queryTimeoutSeconds(), query.dataScopeResourceCode(), query.dataScopeEnforcement(), query.securityScopeContractDigest());
    }

    private static BiPublishedQuery query() {
        return new BiPublishedQuery(21L, "REPORTING_QUERY", 22L, 1, "a".repeat(64), 31L, 32L, "b".repeat(64), "{\"type\":\"object\",\"properties\":{"
                        + "\"from\":{\"type\":\"string\",\"format\":\"date\"},"
                        + "\"region\":{\"type\":\"string\"}},"
                        + "\"required\":[\"from\"]}", "[{\"name\":\"value\",\"type\":\"integer\"}]", 1_000, 30, "order:order", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(41L, "tenant-41", "ADMIN", "Tenant 41", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Designer", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "11111111111111111111111111111111");
    }

    private static final class RecordingTransactions implements TransactionOperations {

        private boolean inside;
        private int calls;
        private int rollbacks;
        private Runnable before = () -> { };
        private Runnable onRollback = () -> { };

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            calls++;
            before.run();
            inside = true;
            try {
                return action.doInTransaction(mock(TransactionStatus.class));
            } catch (RuntimeException exception) {
                rollbacks++;
                onRollback.run();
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
