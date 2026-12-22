package io.saasforge.bi.application.release;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.dataset.BiDatasetValidator;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiNativePublicationRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiNativeApplicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-28T08:00:00Z");
    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semantics = mock(BiSemanticRepository.class);
    private final BiDatasetQueryPort queries = mock(BiDatasetQueryPort.class);
    private final BiMetadataReleaseService releases = mock(BiMetadataReleaseService.class);
    private final BiNativePublicationRepository publications = mock(BiNativePublicationRepository.class);
    private final BiDatasetSchemaContract schemas = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(900L);
    private BiDataset dataset;
    private BiMetric metric;
    private BiDatasetVersion sealedDataset;
    private BiMetricVersion sealedMetric;
    private BiDatasetVersion nativeDataset;
    private BiMetricVersion nativeMetric;
    private BiNativeApplicationService service;

    @Test
    void pinnedDatasetKeepsTheNativeHeadAndRecordsItsOwnedPublication() {
        when(datasets.insertPinned(any(), anyLong())).thenReturn(true);
        var before = service.inspectDataset(context(2L),501L);
        var installation = new io.saasforge.metadata.installation.NativeInstallationReference(700L,1,"f".repeat(64));
        var result = service.finalizeDataset(context(2L),installation,801L,211L,
                io.saasforge.bi.application.common.BiDependencySelection.CURRENT,before,BiPublicationDisposition.PINNED,false, null);
        assertThat(result.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(result.after()).isEqualTo(before);
        verify(datasets, never()).publishNative(any(), any(), any(), anyLong());
        verify(publications).record(new BiNativePublication(2L,700L,1,"f".repeat(64),BiPublicationKind.DATASET,501L,
                result.version().versionId(),801L,result.version().contentDigest(),BiPublicationDisposition.PINNED,701L,NOW));
    }

    @Test
    void pinnedMetricKeepsItsHeadAndValidatesItsExactDataset() {
        var datasetResult = publishDataset(context(2L),700L,801L,211L,service.inspectDataset(context(2L),501L),false);
        when(semantics.insertPinnedMetric(any(), anyLong())).thenReturn(true);
        var before = service.inspectMetric(context(2L),601L);
        var installation = new io.saasforge.metadata.installation.NativeInstallationReference(700L,1,"f".repeat(64));
        var result = service.finalizeMetric(context(2L),installation,802L,datasetResult.version().versionId(),
                io.saasforge.bi.application.common.BiDependencySelection.PINNED,before,BiPublicationDisposition.PINNED,false, null);
        assertThat(result.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(result.version().datasetVersionId()).isEqualTo(datasetResult.version().versionId());
        assertThat(result.after()).isEqualTo(before);
        verify(semantics, never()).publishNativeMetric(any(), any(), any(), anyLong());
    }

    @Test
    void pinnedMetricDoesNotImplicitlyReuseAnExistingPublicationWithTheSameDigest() {
        var datasetResult = publishDataset(context(2L), 700L, 801L, 211L, service.inspectDataset(context(2L), 501L), false);
        var existing = publishMetric(context(2L), 700L, 802L, datasetResult.version().versionId(),
                service.inspectMetric(context(2L), 601L), false);
        when(semantics.insertPinnedMetric(any(), anyLong())).thenReturn(true);
        var expected = service.inspectMetric(context(2L), 601L);
        var pinned = service.finalizeMetric(context(2L),
                new io.saasforge.metadata.installation.NativeInstallationReference(700L, 1, "f".repeat(64)),
                802L, datasetResult.version().versionId(), io.saasforge.bi.application.common.BiDependencySelection.PINNED,
                expected, BiPublicationDisposition.PINNED, false, null);
        assertThat(pinned.version().versionId()).isNotEqualTo(existing.version().versionId());
        assertThat(pinned.version().status()).isEqualTo(BiVersionStatus.ARCHIVED);
        assertThat(pinned.before()).isEqualTo(expected);
        assertThat(pinned.after()).isEqualTo(expected);
    }

    @BeforeEach
    void setup() {
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        dataset = BiDataset.create(501L, 2L, "SALES", "Sales", null, 701L, NOW);
        metric = BiMetric.create(601L, 2L, 501L, "TOTAL", "Total", null, 701L, NOW);
        var datasetDraft = BiDatasetVersion.draft(801L, 2L, 501L, 1, query(111L, "a"), List.of(), 100, 10, 180, 701L, NOW);
        var metricDraft = BiMetricVersion.draft(802L, 2L, 601L, 1, 501L, 801L, "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, null, "HKD", MetricEmptyValuePolicy.ZERO, 701L, NOW);
        var schema = new io.saasforge.bi.application.dataset.BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        sealedDataset = datasetDraft.seal(new BiDatasetValidator(schema, clock).validate(datasetDraft, query(111L, "a")), 701L, NOW);
        sealedMetric = metricDraft.seal(new BiSemanticValidator(schema, clock).validateMetric(metric, metricDraft,
                dataset, sealedDataset, io.saasforge.bi.application.common.BiDependencySelection.INSTALLATION), 701L, NOW);
        when(datasets.find(2L, 501L)).thenAnswer(i -> Optional.of(dataset));
        when(datasets.lock(2L, 501L)).thenAnswer(i -> Optional.of(dataset));
        when(semantics.findMetric(2L, 601L)).thenAnswer(i -> Optional.of(metric));
        when(semantics.lockMetric(2L, 601L)).thenAnswer(i -> Optional.of(metric));
        when(releases.verifyDataset(any(), eq(700L), eq(801L))).thenReturn(sealedDataset);
        when(releases.verifyMetric(any(), eq(700L), eq(802L))).thenReturn(sealedMetric);
        when(releases.installedDatasetContent(any(), eq(700L), eq(801L))).thenReturn(
                datasetContent(new BiPortableContent.Parent("SALES", "Sales", null, true)));
        when(releases.installedMetricContent(any(), eq(700L), eq(802L))).thenReturn(
                new BiPortableContent.Metric(new BiPortableContent.Parent("TOTAL", "Total", null, true), 1,
                        new BiPortableContent.Reference("BI_DATASET_VERSION", "SALES", 1), "amount", MetricAggregation.SUM,
                        DimensionValueType.DECIMAL, null, "HKD", MetricEmptyValuePolicy.ZERO));
        when(datasets.restoreNative(any(), any(), any(), anyLong())).thenAnswer(i -> { dataset = i.getArgument(0); return true; });
        when(queries.resolvePublishedQuery(any(), eq(211L))).thenReturn(query(211L, "a"));
        when(queries.resolveSelectedQuery(any(),eq(211L),any())).thenReturn(query(211L,"a"));
        when(datasets.findPreparedVersion(eq(2L),eq(501L),any())).thenReturn(Optional.of(sealedDataset));
        when(semantics.findPreparedMetricVersion(eq(2L),eq(601L),any())).thenReturn(Optional.of(sealedMetric));
        when(datasets.nextRevisionNo(2L, 501L)).thenReturn(3);
        when(semantics.nextMetricRevisionNo(2L, 601L)).thenReturn(3);
        when(datasets.publishNative(any(), any(), any(), anyLong())).thenAnswer(i -> {
            nativeDataset = i.getArgument(0);
            dataset = i.getArgument(1);
            return true;
        });
        when(semantics.publishNativeMetric(any(), any(), any(), anyLong())).thenAnswer(i -> {
            nativeMetric = i.getArgument(0);
            metric = i.getArgument(1);
            return true;
        });
        when(datasets.findPinnedAggregate(eq(2L), anyLong())).thenAnswer(i -> Optional.ofNullable(nativeDataset));
        service = new BiNativeApplicationService(datasets, semantics, queries, releases, publications,
                new BiDatasetValidator(schemas, clock), new BiSemanticValidator(schemas, clock), clock, ids::incrementAndGet);
    }

    @AfterEach
    void clearTransaction() {
        org.springframework.transaction.support.TransactionSynchronizationManager.clear();
    }

    private BiNativeApplicationService.AppliedDataset publishDataset(SecurityContext context, Long installationId,
            Long candidateId, Long queryId, BiNativeApplicationService.Head before, boolean replace) {
        return service.finalizeDataset(context,new io.saasforge.metadata.installation.NativeInstallationReference(installationId,1,"f".repeat(64)),
                candidateId,queryId,io.saasforge.bi.application.common.BiDependencySelection.CURRENT,before,BiPublicationDisposition.CURRENT,replace, null);
    }

    private BiNativeApplicationService.AppliedMetric publishMetric(SecurityContext context, Long installationId,
            Long candidateId, Long datasetId, BiNativeApplicationService.Head before, boolean replace) {
        return service.finalizeMetric(context,new io.saasforge.metadata.installation.NativeInstallationReference(installationId,1,"f".repeat(64)),
                candidateId,datasetId,io.saasforge.bi.application.common.BiDependencySelection.CURRENT,before,BiPublicationDisposition.CURRENT,replace, null);
    }

    @Test
    void previewOnlyReusesAnEnabledExactNativeDependencyAndDoesNotAllocateVersions() {
        assertThat(service.canReuseDataset(context(2L), 700L, 801L, 211L)).isFalse();
        assertThat(ids.get()).isEqualTo(900L);
        var applied = publishDataset(context(2L), 700L, 801L, 211L,
                service.inspectDataset(context(2L), 501L), false);
        assertThat(service.canReuseDataset(context(2L), 700L, 801L, 211L)).isTrue();
        var count = ids.get();
        assertThat(service.canReuseMetric(context(2L), 700L, 802L, applied.version().versionId())).isFalse();
        assertThat(ids.get()).isEqualTo(count);
        var result = publishMetric(context(2L), 700L, 802L, applied.version().versionId(),
                service.inspectMetric(context(2L), 601L), false);
        when(semantics.findPinnedMetric(2L, result.version().versionId())).thenReturn(Optional.of(result.version()));
        assertThat(service.canReuseMetric(context(2L), 700L, 802L, applied.version().versionId())).isTrue();
        dataset = dataset.withPublishedVersion(applied.version().versionId(), false, 701L, NOW);
        assertThat(service.canReuseDataset(context(2L), 700L, 801L, 211L)).isFalse();
    }

    @Test
    void publishesDatasetAndMetricWithRemappedNativeVersionsAndPreservesDraftsAndSeals() {
        var draft = BiDatasetVersion.draft(803L, 2L, 501L, 2, query(111L, "a"), List.of(), 100, 10, 180, 701L, NOW);
        when(datasets.findDraftAggregate(2L, 501L)).thenReturn(Optional.of(draft));
        var before = service.inspectDataset(context(2L), 501L);
        var result = publishDataset(context(2L), 700L, 801L, 211L, before, false);
        assertThat(result.version().status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(result.version().exchangeQueryVersionId()).isEqualTo(211L);
        assertThat(result.version().versionId()).isNotEqualTo(801L);
        assertThat(result.after().draftDigest()).isEqualTo(before.draftDigest());
        assertThat(result.after().enabled()).isTrue();
        var appliedMetric = publishMetric(context(2L), 700L, 802L, result.version().versionId(),
                service.inspectMetric(context(2L), 601L), false);
        assertThat(appliedMetric.version().datasetVersionId()).isEqualTo(result.version().versionId());
        assertThat(appliedMetric.version().status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(sealedDataset.status()).isEqualTo(BiVersionStatus.SEALED);
        assertThat(sealedMetric.status()).isEqualTo(BiVersionStatus.SEALED);
        verify(datasets, never()).replaceDraftAggregate(any(), anyLong());
        verify(semantics, never()).replaceMetricDraft(any(), anyLong());
    }

    @Test
    void formalDatasetIsReusableThroughOrdinaryReadWithNonemptyRowsAndNoReleaseBinding() {
        var applied = publishDataset(context(2L), 700L, 801L, 211L,
                service.inspectDataset(context(2L), 501L), false);
        var loader = mock(io.saasforge.bi.application.dashboard.BiDatasetLoader.class);
        when(loader.load(any(), any(), eq(false))).thenAnswer(invocation -> {
            io.saasforge.bi.application.dashboard.BiDatasetPlan plan = invocation.getArgument(1);
            assertThat(plan.bindingId()).isNull();
            assertThat(plan.datasetVersion().exchangeQueryVersionId()).isEqualTo(211L);
            return io.saasforge.bi.application.dashboard.BiDatasetLoadResult.loaded(
                    new io.saasforge.bi.application.port.BiDatasetQueryResult(List.of("amount"), List.of(
                            new io.saasforge.bi.application.port.BiDatasetRow(java.util.Map.of("amount",
                                    new io.saasforge.bi.application.port.BiScalar(io.saasforge.bi.application.port.BiScalarType.DECIMAL,
                                            new java.math.BigDecimal("12.50"))))), NOW), false, NOW);
        });
        var reader = new io.saasforge.bi.application.dataset.PublishedBiReadService(datasets, semantics, loader);
        assertThat(reader.resolveDatasetForReporting(context(2L), null, applied.version().versionId(),
                io.saasforge.bi.application.dataset.PublishedBiResolutionMode.INSPECT).datasetVersionId())
                .isEqualTo(applied.version().versionId());
        assertThat(reader.loadPinnedDataset(context(2L), applied.version().versionId(), java.util.Map.of(), false, 10)
                .result().rows()).hasSize(1);
    }

    @Test
    void publishesCompleteDesiredParentStateAndRestoresItsPreviousPresentation() {
        var before = service.inspectDataset(context(2L), 501L);
        var desired = new BiPortableContent.Parent("SALES", "新版销售", "新版说明", false);
        when(releases.installedDatasetContent(any(), eq(700L), eq(801L))).thenReturn(datasetContent(desired));
        var result = publishDataset(context(2L), 700L, 801L, 211L, before, false);
        assertThat(result.after().name()).isEqualTo("新版销售");
        assertThat(result.after().description()).isEqualTo("新版说明");
        assertThat(result.after().enabled()).isFalse();
        service.restoreDataset(context(2L), result.after(), before);
        assertThat(service.inspectDataset(context(2L), 501L).name()).isEqualTo("Sales");
        assertThat(service.inspectDataset(context(2L), 501L).description()).isNull();
        assertThat(service.inspectDataset(context(2L), 501L).currentPublishedVersionId()).isNull();
    }

    @Test
    void rejectsOtherAppAndStaleHead() {
        assertThatThrownBy(() -> service.inspectDataset(context(3L), 501L)).hasMessage("BI_NATIVE_DATASET_UNAVAILABLE");
        var before = service.inspectDataset(context(2L), 501L);
        publishDataset(context(2L), 700L, 801L, 211L, before, false);
        assertThatThrownBy(() -> publishDataset(context(2L), 700L, 801L, 211L, before, true))
                .isInstanceOf(io.saasforge.error.ApplicationException.class).hasMessage("BI_NATIVE_HEAD_CHANGED");
    }

    @Test
    void rejectsChangedQueryContractBeforeWritingAnyNativeVersion() {
        when(queries.resolvePublishedQuery(any(), eq(211L))).thenReturn(query(211L, "b"));
        when(queries.resolveSelectedQuery(any(),eq(211L),any())).thenReturn(query(211L,"b"));
        assertThatThrownBy(() -> publishDataset(context(2L), 700L, 801L, 211L,
                service.inspectDataset(context(2L), 501L), false)).hasMessage("BI_NATIVE_QUERY_CHANGED");
        verify(datasets, never()).publishNative(any(), any(), any(), anyLong());
    }

    private BiPortableContent.Dataset datasetContent(BiPortableContent.Parent parent) {
        var query = query(111L, "a");
        return new BiPortableContent.Dataset(parent, 1, new BiPortableContent.Reference("EXCHANGE_QUERY_VERSION", "sales", 1),
                query.parameterSchemaSnapshot(), query.outputSchemaSnapshot(), List.of(), query.dataScopeResourceCode(),
                query.dataScopeEnforcement(), query.securityScopeContractDigest(), 100, 10, 180);
    }

    private BiPublishedQuery query(Long version, String digest) {
        return new BiPublishedQuery(101L, "sales", version, 1, digest.repeat(64), 201L, 211L, "c".repeat(64),
                "{\"type\":\"object\",\"properties\":{}}", "[{\"name\":\"amount\",\"type\":\"decimal\",\"sensitive\":false}]",
                1000, 30, "bi:dataset", BiDataScopeEnforcement.SQL_GUARD, "d".repeat(64));
    }

    private SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(41L, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(app, "app" + app, "App", 1L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Operator", "INTERNAL"),
                Set.of(), Set.of("bi:dataset:read", "bi:dataset:write", "bi:dataset:publish",
                "bi:semantic:read", "bi:semantic:write", "bi:semantic:publish"), List.of(), "test");
    }
}
