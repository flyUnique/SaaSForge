package io.saasforge.app.metadatapublication.adapter.data;

import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataMetadataPublicationProviderTest {
    private final MetadataVersionProvider history = mock(MetadataVersionProvider.class);
    private final BiDatasetApplicationService datasets = mock(BiDatasetApplicationService.class);
    private final BiDatasetRepository repository = mock(BiDatasetRepository.class);

    @ParameterizedTest
    @ValueSource(strings = {"BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART", "BI_DASHBOARD"})
    void everyBiKindRequiresItsOwnPublishPermissionAndDraftLifecycle(String type) {
        var provider = switch (type) {
            case "BI_DATASET" -> BiMetadataPublicationProvider.dataset(history, datasets, repository);
            case "BI_DIMENSION" -> BiMetadataPublicationProvider.dimension(history,
                    mock(BiSemanticApplicationService.class), mock(BiSemanticRepository.class));
            case "BI_METRIC" -> BiMetadataPublicationProvider.metric(history,
                    mock(BiSemanticApplicationService.class), mock(BiSemanticRepository.class));
            case "BI_CHART" -> BiMetadataPublicationProvider.chart(history,
                    mock(BiChartApplicationService.class), mock(BiChartRepository.class));
            default -> BiMetadataPublicationProvider.dashboard(history,
                    mock(BiDashboardApplicationService.class), mock(BiDashboardRepository.class));
        };
        String group = switch (type) {
            case "BI_DIMENSION", "BI_METRIC" -> "semantic";
            default -> type.substring(3).toLowerCase(java.util.Locale.ROOT);
        };
        var caller = context(2L, Set.of("bi:" + group + ":publish", "bi:" + group + ":read"));
        assertThat(provider.resourceType()).isEqualTo(type);
        assertThat(provider.actions(caller, revision(type, 2L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE")))
                .singleElement().satisfies(action -> assertThat(action.available()).isTrue());
        assertThat(provider.actions(caller, revision(type, 2L, MetadataScope.APP, "PUBLISHED", "201:7:digest", "ONLINE")))
                .singleElement().satisfies(action -> assertThat(action.available()).isFalse());
        assertThat(provider.actions(context(2L, Set.of("bi:" + group + ":read")),
                revision(type, 2L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE")))
                .singleElement().satisfies(action -> assertThat(action.available()).isFalse());
    }

    @Test
    void reportPublicationUsesStableCodeAndSelectedDraftId() {
        var definitions = mock(ReportDefinitionRepository.class);
        var reports = mock(ReportDefinitionApplicationService.class);
        var provider = new ReportMetadataPublicationProvider(history, reports, definitions);
        var expected = revision("REPORT", 2L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE");
        var caller = context(2L, Set.of("report:definition:publish"));
        when(history.get(caller, expected.identity(), 201L)).thenReturn(expected);
        when(definitions.findByCode(2L, "100")).thenReturn(Optional.of(
                ReportDefinition.create(100L, 2L, "100", "Report", null, 201L, 42L, Instant.EPOCH)));
        var published = mock(ReportVersion.class);
        when(published.id()).thenReturn(201L);
        when(reports.publishExact(caller, 100L, 201L, 7L)).thenReturn(published);
        assertThat(provider.execute(caller, expected, Action.PUBLISH, "checked")).isEqualTo(201L);
        verify(reports).publishExact(caller, 100L, 201L, 7L);
    }

    @Test
    void datasetPublishesSelectedNativeVersionWithBothRealCasValuesForTwoApps() {
        var provider = BiMetadataPublicationProvider.dataset(history, datasets, repository);
        for (long appId : List.of(2L, 3L)) {
            var caller = context(appId, Set.of("bi:dataset:publish"));
            var expected = revision("BI_DATASET", appId, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE");
            when(history.get(caller, expected.identity(), 201L)).thenReturn(expected);
            when(repository.find(appId, 100L)).thenReturn(Optional.of(new BiDataset(100L, appId, "SAME", "Same", null,
                    null, false, 42L, 42L, Instant.EPOCH, Instant.EPOCH, 13L)));
            var published = mock(BiDatasetVersion.class);
            when(published.versionId()).thenReturn(201L);
            when(datasets.publish(caller, 201L, 7L, 13L)).thenReturn(published);
            assertThat(provider.execute(caller, expected, Action.PUBLISH, "checked")).isEqualTo(201L);
            verify(datasets).publish(caller, 201L, 7L, 13L);
        }
    }

    @Test
    void readPermissionCannotPublishOrAdvertisePublication() {
        var provider = BiMetadataPublicationProvider.dataset(history, datasets, repository);
        var expected = revision("BI_DATASET", 2L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE");
        var caller = context(2L, Set.of("bi:dataset:read"));
        assertThat(provider.actions(caller, expected)).singleElement().satisfies(action -> assertThat(action.available()).isFalse());
        assertThatThrownBy(() -> provider.execute(caller, expected, Action.PUBLISH, "checked")).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(datasets, repository);
    }

    @Test
    void crossAppAndTenantScopeAreRejectedBeforeNativeCalls() {
        var provider = BiMetadataPublicationProvider.dataset(history, datasets, repository);
        var caller = context(2L, Set.of("bi:dataset:publish"));
        assertThatThrownBy(() -> provider.execute(caller,
                revision("BI_DATASET", 3L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE"), Action.PUBLISH, "checked"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.execute(caller,
                revision("BI_DATASET", 2L, MetadataScope.TENANT, "DRAFT", "201:7:digest", "ONLINE"), Action.PUBLISH, "checked"))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(datasets, repository);
    }

    @Test
    void changedNativeRevisionIsRejectedBeforePublication() {
        var provider = BiMetadataPublicationProvider.dataset(history, datasets, repository);
        var caller = context(2L, Set.of("bi:dataset:publish"));
        var expected = revision("BI_DATASET", 2L, MetadataScope.APP, "DRAFT", "201:7:digest", "ONLINE");
        when(history.get(caller, expected.identity(), 201L)).thenReturn(
                revision("BI_DATASET", 2L, MetadataScope.APP, "DRAFT", "201:8:changed", "ONLINE"));
        assertThatThrownBy(() -> provider.execute(caller, expected, Action.PUBLISH, "checked"))
                .hasMessageContaining("变化");
        verifyNoInteractions(datasets, repository);
    }

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void exchangeActionsKeepSubmissionAndApprovalSeparateAndReserveAppScope(ExchangeResourceType type) {
        var provider = new ExchangeMetadataPublicationProvider(type, history, mock(ExchangeApprovalService.class));
        String group = type.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        var caller = context(2L, Set.of("data-exchange:" + group + ":submit", "data-exchange:" + group + ":approve"));
        String resourceType = "EXCHANGE_" + type.name();
        assertThat(provider.actions(caller, revision(resourceType, 2L, MetadataScope.TENANT, "DRAFT", "201:digest", "ONLINE")))
                .filteredOn(action -> action.available()).singleElement()
                .satisfies(action -> assertThat(action.action()).isEqualTo(Action.SUBMIT));
        assertThat(provider.actions(caller, revision(resourceType, 2L, MetadataScope.TENANT, "PENDING_REVIEW", "201:digest", "ONLINE")))
                .filteredOn(action -> action.available()).singleElement()
                .satisfies(action -> assertThat(action.action()).isEqualTo(Action.APPROVE));
        assertThat(provider.actions(caller, revision(resourceType, 2L, MetadataScope.APP, "DRAFT", "201:digest", "ONLINE")))
                .allSatisfy(action -> assertThat(action.available()).isFalse());
    }

    @Test
    void exchangeApprovalKeepsExactDigestAndDoesNotAutoSubmit() {
        var approvals = mock(ExchangeApprovalService.class);
        var provider = new ExchangeMetadataPublicationProvider(ExchangeResourceType.QUERY, history, approvals);
        var caller = context(2L, Set.of("data-exchange:query:approve"));
        var expected = revision("EXCHANGE_QUERY", 2L, MetadataScope.TENANT, "PENDING_REVIEW", "201:digest", "ONLINE");
        when(history.get(caller, expected.identity(), 201L)).thenReturn(expected);
        when(approvals.approveExact(caller, ExchangeResourceType.QUERY, 201L, "digest"))
                .thenReturn(new VersionView(ExchangeResourceType.QUERY, 100L, 201L, 1,
                        ExchangeConfigSource.ONLINE, ExchangeVersionStatus.PUBLISHED, "digest"));
        assertThat(provider.execute(caller, expected, Action.APPROVE, "checked")).isEqualTo(201L);
        verify(approvals).approveExact(caller, ExchangeResourceType.QUERY, 201L, "digest");
        assertThat(provider.actions(caller, expected)).filteredOn(action -> action.action() == Action.SUBMIT)
                .singleElement().satisfies(action -> assertThat(action.available()).isFalse());
    }

    @Test
    void codeRegisteredExchangeVersionCannotBePublishedThroughOnlineActions() {
        var approvals = mock(ExchangeApprovalService.class);
        var provider = new ExchangeMetadataPublicationProvider(ExchangeResourceType.DATA_SOURCE, history, approvals);
        var expected = revision("EXCHANGE_DATA_SOURCE", 2L, MetadataScope.TENANT, "DRAFT", "201:digest", "CODE");
        var caller = context(2L, Set.of("data-exchange:data-source:submit"));
        assertThat(provider.actions(caller, expected)).allSatisfy(action -> assertThat(action.available()).isFalse());
        assertThatThrownBy(() -> provider.execute(caller, expected, Action.SUBMIT, "checked")).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(approvals);
    }

    private static MetadataRevision revision(String type, Long appId, MetadataScope scope, String lifecycle,
                                             String contentRevision, String source) {
        var identity = scope == MetadataScope.TENANT
                ? new MetadataIdentity(scope, appId, 9L, type, "100")
                : new MetadataIdentity(scope, appId, type, "100");
        return new MetadataRevision(201L, identity, 1, null, null,
                new MetadataSnapshotCodec().project(1, Map.of("source", source)), null, 42L,
                null, null, Instant.EPOCH, lifecycle, false, contentRevision, null);
    }

    private static SecurityContext context(Long appId, Set<String> permissions) {
        return new SecurityContext(new TenantContext(9L, "tenant", "ADMIN", "Tenant", 1),
                new AppContext(appId, "app", "App", 1), Set.of(9L),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), permissions,
                List.of(), null, Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 55L);
    }
}
