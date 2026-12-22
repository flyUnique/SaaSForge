package io.saasforge.bi.application.dataset;

import io.saasforge.bi.application.common.BiRepositoryTransactionRequiredException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDatasetLoadResult;
import io.saasforge.bi.application.dashboard.BiDatasetLoader;
import io.saasforge.bi.application.dashboard.BiDatasetPlan;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublishedBiReadServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-21T00:00:00Z");

    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semantics = mock(BiSemanticRepository.class);
    private final BiDatasetLoader loader = mock(BiDatasetLoader.class);
    private final BiReleaseAccessPort releaseAccess = mock(BiReleaseAccessPort.class);
    private final PublishedBiReadService service = new PublishedBiReadService(
            datasets, semantics, loader);
    private final PublishedBiReadService releaseService = new PublishedBiReadService(
            datasets, semantics, loader, releaseAccess);

    @Test
    void boundedPinnedExecutionKeepsVersionAndTrustedContextWhilePassingBudget() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(version(
                100L, BiVersionStatus.ARCHIVED)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        when(loader.load(eq(context()), any(), eq(false))).thenAnswer(invocation -> {
            BiDatasetPlan plan = invocation.getArgument(1);
            assertThat(plan.maximumRows()).isEqualTo(2);
            assertThat(plan.datasetVersion().maxRows()).isEqualTo(100);
            assertThat(plan.datasetVersion().versionId()).isEqualTo(100L);
            return BiDatasetLoadResult.loaded(new BiDatasetQueryResult(
                    List.of("amount"), List.of(), NOW), false, NOW);
        });

        assertThat(service.loadPinnedDataset(context(), 100L, Map.of(), false, 2)
                .result().rows()).isEmpty();
    }

    @Test
    void publicationRequiresAnEnabledCurrentPublishedDatasetVersion() {
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        when(datasets.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(version(
                101L, BiVersionStatus.PUBLISHED)));

        PublishedBiDatasetContract contract = service.resolveDatasetForReporting(
                context(), null, 101L, PublishedBiResolutionMode.INSPECT);

        assertThat(contract.datasetVersionId()).isEqualTo(101L);
        assertThat(contract.contentDigest()).isEqualTo(version(101L,
                BiVersionStatus.PUBLISHED).contentDigest());
        assertThat(contract.maximumRows()).isEqualTo(100);
        assertThat(contract.outputFields())
                .extracting(PublishedBiDatasetContract.OutputField::fieldKey)
                .containsExactly("amount");
        assertThat(contract.outputFields().getFirst().valueType()).isEqualTo("decimal");
    }

    @Test
    void sealedDatasetIsInvisibleToOrdinaryReadsButAvailableThroughExactBinding() {
        BiDatasetVersion sealed = sealedVersion(100L);
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(sealed));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(null, false)));
        when(loader.load(eq(context()), any(), eq(false))).thenAnswer(invocation -> {
            BiDatasetPlan plan = invocation.getArgument(1);
            assertThat(plan.bindingId()).isEqualTo(701L);
            assertThat(plan.installedDigest()).isEqualTo("d".repeat(64));
            assertThat(plan.validationOnly()).isTrue();
            return BiDatasetLoadResult.loaded(new BiDatasetQueryResult(
                    List.of("amount"), List.of(), NOW), false, NOW);
        });

        assertThatThrownBy(() -> service.verifyDatasetVersionForReporting(context(), 100L))
                .isInstanceOf(BiRuntimeException.class)
                .hasMessage("BI Dataset dependency is unavailable");

        PublishedBiDatasetReadResult result = releaseService.loadReleaseDataset(
                context(), 701L, "d".repeat(64), 100L, Map.of(), false, 100, true);

        assertThat(result.datasetVersion()).isEqualTo(sealed);
        verify(releaseAccess).requireAllowed(
                context(), 701L, PublishedBiReadService.DATASET_RESOURCE_TYPE, 100L, true);
    }

    @Test
    void supersededExplicitVersionIsRejectedForPublication() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(version(
                100L, BiVersionStatus.ARCHIVED)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));

        assertThatThrownBy(() -> service.resolveDatasetForReporting(
                context(), null, 100L, PublishedBiResolutionMode.INSPECT))
                .isInstanceOf(BiRuntimeException.class)
                .hasMessage("BI Dataset dependency is unavailable");
    }

    @Test
    void explicitPinnedPublicationResolvesAndLocksOnlyNamedExecutableVersions() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(version(100L, BiVersionStatus.ARCHIVED)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        when(datasets.lock(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        when(semantics.findPinnedMetric(1L, 1000L)).thenReturn(Optional.of(metricVersion(1000L, BiVersionStatus.ARCHIVED)));
        when(semantics.findMetric(1L, 11L)).thenReturn(Optional.of(metric(1001L, true)));
        when(semantics.lockMetric(1L, 11L)).thenReturn(Optional.of(metric(1001L, true)));

        assertThat(service.resolveDatasetForReporting(context(), null, 100L, PublishedBiResolutionMode.INSPECT_PINNED)
                .datasetVersionId()).isEqualTo(100L);
        assertThat(service.resolveMetricForReporting(context(), null, 1000L, PublishedBiResolutionMode.INSPECT_PINNED)
                .metricVersionId()).isEqualTo(1000L);
        assertThat(service.resolveDatasetForReporting(context(), null, 100L, PublishedBiResolutionMode.LOCK_PINNED_FOR_PUBLICATION)
                .datasetVersionId()).isEqualTo(100L);
        assertThat(service.resolveMetricForReporting(context(), null, 1000L, PublishedBiResolutionMode.LOCK_PINNED_FOR_PUBLICATION)
                .metricVersionId()).isEqualTo(1000L);
        verify(datasets).lock(1L, 10L);
        verify(semantics).lockMetric(1L, 11L);
        assertThatThrownBy(() -> service.resolveDatasetForReporting(context(), 10L, null, PublishedBiResolutionMode.INSPECT_PINNED))
                .hasMessage("BI_PINNED_VERSION_ID_REQUIRED");
        assertThatThrownBy(() -> service.resolveMetricForReporting(context(), 11L, null, PublishedBiResolutionMode.INSPECT_PINNED))
                .hasMessage("BI_PINNED_VERSION_ID_REQUIRED");
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, false)));
        assertThatThrownBy(() -> service.resolveDatasetForReporting(context(), null, 100L, PublishedBiResolutionMode.INSPECT_PINNED))
                .isInstanceOf(BiRuntimeException.class);
    }

    @Test
    void executionVerificationAllowsArchivedNonCurrentDatasetAndMetricVersions() {
        BiDatasetVersion archivedDataset = version(100L, BiVersionStatus.ARCHIVED);
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(archivedDataset));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        BiMetricVersion archivedMetric = metricVersion(1000L, BiVersionStatus.ARCHIVED);
        when(semantics.findPinnedMetric(1L, 1000L)).thenReturn(Optional.of(archivedMetric));
        when(semantics.findMetric(1L, 11L)).thenReturn(Optional.of(metric(1001L, true)));

        PublishedBiDatasetContract datasetContract =
                service.verifyDatasetVersionForReporting(context(), 100L);
        PublishedBiMetricContract metricContract =
                service.verifyMetricVersionForReporting(context(), 1000L);

        assertThat(datasetContract.datasetVersionId()).isEqualTo(100L);
        assertThat(datasetContract.revisionNo()).isEqualTo(archivedDataset.revisionNo());
        assertThat(datasetContract.contentDigest()).isEqualTo(archivedDataset.contentDigest());
        assertThat(metricContract.metricVersionId()).isEqualTo(1000L);
        assertThat(metricContract.revisionNo()).isEqualTo(archivedMetric.revisionNo());
        assertThat(metricContract.contentDigest()).isEqualTo(archivedMetric.contentDigest());

        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, false)));
        assertThatThrownBy(() -> service.verifyDatasetVersionForReporting(context(), 100L))
                .isInstanceOf(BiRuntimeException.class)
                .hasMessage("BI Dataset dependency is unavailable");
    }

    @Test
    void pinnedExecutionAllowsArchivedVersionButRejectsDisabledStableResource() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(version(
                100L, BiVersionStatus.ARCHIVED)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, true)));
        when(loader.load(any(), any(), eq(false))).thenReturn(BiDatasetLoadResult.loaded(
                new BiDatasetQueryResult(List.of("amount"), List.of(new BiDatasetRow(Map.of(
                        "amount", new BiScalar(BiScalarType.DECIMAL,
                        new java.math.BigDecimal("1.00"))))), NOW), false, NOW));

        assertThatCode(() -> service.loadPinnedDataset(context(), 100L, Map.of(), false))
                .doesNotThrowAnyException();
        ArgumentCaptor<BiDatasetPlan> plan = ArgumentCaptor.forClass(BiDatasetPlan.class);
        verify(loader).load(eq(context()), plan.capture(), eq(false));
        assertThat(plan.getValue().datasetVersion().versionId()).isEqualTo(100L);

        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(101L, false)));
        assertThatThrownBy(() -> service.loadPinnedDataset(context(), 100L, Map.of(), false))
                .isInstanceOf(BiRuntimeException.class)
                .hasMessage("BI Dataset dependency is unavailable");
    }

    @Test
    void pinnedExecutionTranslatesViewerFiltersToQueryParameters() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(
                versionWithViewerFilter(100L)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(100L, true)));
        when(loader.load(any(), any(), eq(false))).thenReturn(BiDatasetLoadResult.loaded(
                new BiDatasetQueryResult(List.of("amount"), List.of(new BiDatasetRow(Map.of(
                        "amount", new BiScalar(BiScalarType.DECIMAL,
                        new java.math.BigDecimal("1.00"))))), NOW), false, NOW));

        service.loadPinnedDataset(context(), 100L, Map.of(
                "report_region", new BiScalar(BiScalarType.STRING, "HK")), false);

        ArgumentCaptor<BiDatasetPlan> plan = ArgumentCaptor.forClass(BiDatasetPlan.class);
        verify(loader).load(eq(context()), plan.capture(), eq(false));
        assertThat(plan.getValue().parameters()).containsExactly(
                Map.entry("region_filter", new BiScalar(BiScalarType.STRING, "HK")));
    }

    @Test
    void reportingContractExposesOnlyViewerFiltersWithRuntimeRequiredSemantics() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(
                versionWithViewerFilterAndFixedBinding(100L)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(100L, true)));

        PublishedBiDatasetContract contract = service.verifyDatasetVersionForReporting(
                context(), 100L);

        assertThat(contract.inputParameters())
                .containsExactly(new PublishedBiDatasetContract.InputParameter(
                        "report_region", "STRING", false));
    }

    @Test
    void reportingContractRejectsViewerFiltersWithConflictingPublicTypes() {
        when(datasets.findPinnedAggregate(1L, 100L)).thenReturn(Optional.of(
                versionWithConflictingViewerFilters(100L)));
        when(datasets.find(1L, 10L)).thenReturn(Optional.of(dataset(100L, true)));

        assertThatThrownBy(() -> service.verifyDatasetVersionForReporting(context(), 100L))
                .isInstanceOf(BiRuntimeException.class)
                .hasMessage("BI Dataset schema changed");
    }

    @Test
    void lockForPublicationDelegatesToRepositoryAndPropagatesTransactionRequirement() {
        when(datasets.lock(1L, 10L)).thenThrow(new BiRepositoryTransactionRequiredException());

        assertThatThrownBy(() -> service.resolveDatasetForReporting(
                context(), 10L, null, PublishedBiResolutionMode.LOCK_FOR_PUBLICATION))
                .isInstanceOf(BiRepositoryTransactionRequiredException.class);
    }

    @Test
    void catalogOnlyReturnsEnabledCurrentPublishedDatasetsWithBoundedPageSize() {
        when(datasets.count(1L, "sales", true, BiVersionStatus.PUBLISHED)).thenReturn(1L);
        when(datasets.list(1L, "sales", true, BiVersionStatus.PUBLISHED, 0, 100))
                .thenReturn(List.of(dataset(101L, true)));
        when(datasets.findPinnedAggregate(1L, 101L)).thenReturn(Optional.of(version(
                101L, BiVersionStatus.PUBLISHED)));

        PublishedBiCatalogPage<PublishedBiDatasetContract> page =
                service.pageDatasetsForReporting(context(), "sales", 0, 999);

        assertThat(page.items()).singleElement().satisfies(item -> {
            assertThat(item.datasetCode()).isEqualTo("SALES");
            assertThat(item.datasetVersionId()).isEqualTo(101L);
        });
        assertThat(page.limit()).isEqualTo(100);
    }

    @Test
    void catalogUsesTrustedNonDefaultAppForEveryRepositoryQuery() {
        when(datasets.count(2L, "sales", true, BiVersionStatus.PUBLISHED)).thenReturn(1L);
        when(datasets.list(2L, "sales", true, BiVersionStatus.PUBLISHED, 0, 20))
                .thenReturn(List.of(dataset(2L, 101L, true)));
        when(datasets.findPinnedAggregate(2L, 101L)).thenReturn(Optional.of(version(
                2L, 101L, BiVersionStatus.PUBLISHED)));

        PublishedBiCatalogPage<PublishedBiDatasetContract> page =
                service.pageDatasetsForReporting(context(2L), "sales", 0, 20);

        assertThat(page.items()).singleElement().satisfies(item ->
                assertThat(item.datasetVersionId()).isEqualTo(101L));
        verify(datasets).count(2L, "sales", true, BiVersionStatus.PUBLISHED);
        verify(datasets).list(2L, "sales", true, BiVersionStatus.PUBLISHED, 0, 20);
        verify(datasets).findPinnedAggregate(2L, 101L);
    }

    private static BiDataset dataset(Long currentVersion, boolean enabled) {
        return dataset(1L, currentVersion, enabled);
    }

    private static BiDataset dataset(Long appId, Long currentVersion, boolean enabled) {
        return new BiDataset(10L, appId, "SALES", "Sales", null, currentVersion, enabled,
                7L, 7L, NOW, NOW, 0L);
    }

    private static BiDatasetVersion version(Long versionId, BiVersionStatus status) {
        return version(1L, versionId, status);
    }

    private static BiDatasetVersion version(Long appId, Long versionId, BiVersionStatus status) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                versionId, appId, 10L, 1, query(), List.of(), 100, 10, 180, 7L, NOW);
        BiDatasetVersion validated = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
        BiDatasetVersion published = validated.publish(7L, NOW);
        return status == BiVersionStatus.ARCHIVED ? published.archive(7L, NOW) : published;
    }

    private static BiDatasetVersion sealedVersion(Long versionId) {
        var draft = BiDatasetVersion.draft(versionId, 1L, 10L, 4, query(), List.of(), 100, 10, 180, 7L, NOW);
        var validator = new BiDatasetValidator(new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC));
        return draft.seal(validator.validate(draft, query()), 7L, NOW);
    }

    private static BiDatasetVersion versionWithViewerFilter(Long versionId) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                versionId, 1L, 10L, 1, queryWithParameter(),
                List.of(DatasetParameterBinding.viewerFilter(
                        "region_filter", "report_region", true,
                        new BiScalar(BiScalarType.STRING, "ALL"))),
                100, 10, 180, 7L, NOW);
        BiDatasetVersion validated = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
        return validated.publish(7L, NOW);
    }

    private static BiDatasetVersion versionWithViewerFilterAndFixedBinding(Long versionId) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                versionId, 1L, 10L, 1, queryWithParameterAndFixedBinding(),
                List.of(
                        DatasetParameterBinding.viewerFilter(
                                "region_filter", "report_region", true,
                                new BiScalar(BiScalarType.STRING, "ALL")),
                        DatasetParameterBinding.fixed(
                                "internal_segment", true,
                                new BiScalar(BiScalarType.STRING, "ENTERPRISE"))),
                100, 10, 180, 7L, NOW);
        BiDatasetVersion validated = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
        return validated.publish(7L, NOW);
    }

    private static BiDatasetVersion versionWithConflictingViewerFilters(Long versionId) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                versionId, 1L, 10L, 1, queryWithConflictingParameters(),
                List.of(
                        DatasetParameterBinding.viewerFilter(
                                "region_filter", "report_value", false, null),
                        DatasetParameterBinding.viewerFilter(
                                "opened_on", "report_value", false, null)),
                100, 10, 180, 7L, NOW);
        BiDatasetVersion validated = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
        return validated.publish(7L, NOW);
    }

    private static BiMetric metric(Long currentVersion, boolean enabled) {
        return new BiMetric(11L, 1L, 10L, "TOTAL", "Total", null, currentVersion, enabled,
                7L, 7L, NOW, NOW, 0L);
    }

    private static BiMetricVersion metricVersion(Long versionId, BiVersionStatus status) {
        BiMetricVersion draft = BiMetricVersion.draft(versionId, 1L, 11L, 4,
                10L, 100L, "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                "#,##0", "HKD", MetricEmptyValuePolicy.ZERO, 7L, NOW);
        BiMetricVersion validated = draft.withValidation(new BiValidationResult(
                true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
        BiMetricVersion published = validated.publish(7L, NOW);
        return status == BiVersionStatus.ARCHIVED ? published.archive(7L, NOW) : published;
    }

    private static io.saasforge.bi.application.port.BiPublishedQuery query() {
        return new io.saasforge.bi.application.port.BiPublishedQuery(20L, "SALES_QUERY", 21L, 1, "a".repeat(64), 30L, 31L, "b".repeat(64), "{\"type\":\"object\"}", "[{\"name\":\"amount\",\"type\":\"decimal\"}]", 100, 10, "report:read", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static io.saasforge.bi.application.port.BiPublishedQuery queryWithParameter() {
        return new io.saasforge.bi.application.port.BiPublishedQuery(20L, "SALES_QUERY", 21L, 1, "a".repeat(64), 30L, 31L, "b".repeat(64), "{\"type\":\"object\",\"required\":[\"region_filter\"],"
                        + "\"properties\":{\"region_filter\":{\"type\":\"string\"}}}", "[{\"name\":\"amount\",\"type\":\"decimal\"}]", 100, 10, "report:read", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static io.saasforge.bi.application.port.BiPublishedQuery queryWithParameterAndFixedBinding() {
        return new io.saasforge.bi.application.port.BiPublishedQuery(20L, "SALES_QUERY", 21L, 1, "a".repeat(64), 30L, 31L, "b".repeat(64), "{\"type\":\"object\",\"required\":[\"region_filter\",\"internal_segment\"],"
                        + "\"properties\":{\"region_filter\":{\"type\":\"string\"},"
                        + "\"internal_segment\":{\"type\":\"string\"}}}", "[{\"name\":\"amount\",\"type\":\"decimal\"}]", 100, 10, "report:read", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static io.saasforge.bi.application.port.BiPublishedQuery queryWithConflictingParameters() {
        return new io.saasforge.bi.application.port.BiPublishedQuery(20L, "SALES_QUERY", 21L, 1, "a".repeat(64), 30L, 31L, "b".repeat(64), "{\"type\":\"object\",\"properties\":{\"region_filter\":{\"type\":\"string\"},"
                        + "\"opened_on\":{\"type\":\"string\",\"format\":\"date\"}}}", "[{\"name\":\"amount\",\"type\":\"decimal\"}]", 100, 10, "report:read", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
    }

    private static SecurityContext context() {
        return context(1L);
    }

    private static SecurityContext context(long appId) {
        return new SecurityContext(new TenantContext(2L, "tenant", "ADMIN", "Tenant", 1L),
                new AppContext(appId, appId == 1L ? "platform" : "app-b",
                appId == 1L ? "Platform Console" : "Secondary App", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "Designer", "INTERNAL"), Set.of(), Set.of(), List.of(), "t");
    }
    @org.junit.jupiter.api.BeforeEach
    void supplyExactBatchFixture() {
        org.mockito.Mockito.lenient().when(datasets.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> datasets.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semantics.findPinnedDimensions(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semantics.findPinnedDimension(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semantics.findPinnedMetrics(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semantics.findPinnedMetric(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
    }
}
