package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportNativeRouteAdapterTest {
    private final ReportDefinitionRepository definitions = mock(ReportDefinitionRepository.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final ReportVersionDependencyRepository dependencies = mock(ReportVersionDependencyRepository.class);
    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
    private final PublishedExchangeQueryReadService queryRead = mock(PublishedExchangeQueryReadService.class);
    private final ReportBiReadPort biRead = mock(ReportBiReadPort.class);
    private final ReportNativeRouteAdapter adapter = new ReportNativeRouteAdapter(definitions, versions, dependencies,
            datasets, mock(BiSemanticRepository.class), queries, queryRead, biRead, BuiltInReportFunctions.createRegistry(), new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                    List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor())));

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"v1", "v2", "missing", "wrong-version", "wrong-digest"})
    void nativeRendererDependencyRequiresExactDeployedContract(String scenario) {
        var caller = access(1L);
        var head = ReportDefinition.create(20L, 1L, "renderer", "Renderer", null, 21L, 3L, Instant.EPOCH)
                .publish(21L, 3L, Instant.EPOCH);
        var report = mock(ReportVersion.class);
        when(report.id()).thenReturn(21L);
        when(report.appId()).thenReturn(1L);
        when(report.reportDefinitionId()).thenReturn(20L);
        when(report.status()).thenReturn(ReportVersionStatus.PUBLISHED);
        when(report.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(report.compiledPlanDigest()).thenReturn("b".repeat(64));
        var catalog = new io.saasforge.reporting.application.renderer.ReportRendererCatalog(
                List.of(new io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor()));
        String version = scenario.equals("v2") ? "v2" : "v1";
        var dependency = new io.saasforge.reporting.domain.plan.ReportDependency(
                io.saasforge.reporting.domain.plan.ReportDependencyType.REPORT_RENDERER,
                scenario.equals("missing") ? "missing" : "operation_summary", null,
                scenario.equals("wrong-version") ? "unknown" : version,
                scenario.equals("wrong-digest") ? "f".repeat(64) : catalog.contentDigest("operation_summary", version));
        var plan = mock(io.saasforge.reporting.domain.plan.CompiledReportPlan.class);
        when(plan.dependencies()).thenReturn(List.of(dependency));
        when(report.compiledPlan()).thenReturn(plan);
        when(definitions.findByCode(1L, "renderer")).thenReturn(Optional.of(head));
        when(definitions.findById(1L, 20L)).thenReturn(Optional.of(head));
        when(definitions.findByIdForUpdate(1L, 20L)).thenReturn(Optional.of(head));
        when(versions.findById(1L, 21L)).thenReturn(Optional.of(report));
        when(dependencies.findByVersion(1L, 21L)).thenReturn(List.of(dependency));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            if (scenario.equals("v1") || scenario.equals("v2")) {
                var captured = adapter.capture(caller, "renderer");
                adapter.verifyPinned(caller, captured);
            } else {
                assertThatThrownBy(() -> adapter.capture(caller, "renderer"))
                        .hasMessageContaining("METADATA_ROUTE_NATIVE_CHANGED");
            }
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void captureRequiresCurrentPublishedButPinnedExecutionSurvivesHeadChangeAndRejectsSealed() {
        var access = access(1L);
        var definition = ReportDefinition.create(20L, 1L, "report", "Report", null, 21L, 3L, Instant.EPOCH)
                .publish(21L, 3L, Instant.EPOCH);
        var version = mock(ReportVersion.class);
        when(version.id()).thenReturn(21L);
        when(version.appId()).thenReturn(1L);
        when(version.reportDefinitionId()).thenReturn(20L);
        when(version.status()).thenReturn(ReportVersionStatus.PUBLISHED);
        when(version.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(version.compiledPlanDigest()).thenReturn("b".repeat(64));
        var plan = mock(io.saasforge.reporting.domain.plan.CompiledReportPlan.class);
        when(plan.dependencies()).thenReturn(List.of());
        when(version.compiledPlan()).thenReturn(plan);
        when(definitions.findByCode(1L, "report")).thenReturn(Optional.of(definition));
        when(definitions.findById(1L, 20L)).thenReturn(Optional.of(definition));
        when(definitions.findByIdForUpdate(1L, 20L)).thenReturn(Optional.of(definition));
        when(versions.findById(1L, 21L)).thenReturn(Optional.of(version));
        when(dependencies.findByVersion(1L, 21L)).thenReturn(List.of());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var reference = adapter.capture(access, "report");
            assertThat(reference.reportVersionId()).isEqualTo(21L);
            assertThat(reference.contentDigest()).isEqualTo("a".repeat(64));
            var changed = definition.withInstalledState(definition.name(), definition.description(), 22L, true, null, 3L, Instant.EPOCH);
            when(definitions.findById(1L, 20L)).thenReturn(Optional.of(changed));
            when(definitions.findByIdForUpdate(1L, 20L)).thenReturn(Optional.of(changed));
            when(version.status()).thenReturn(ReportVersionStatus.ARCHIVED);
            adapter.verifyPinned(access, reference);
            assertThatThrownBy(() -> adapter.verify(access, "report", reference, true)).hasMessageContaining("METADATA_ROUTE_NATIVE_CHANGED");
            assertThatThrownBy(() -> adapter.verifyPinned(access(2L), reference)).hasMessageContaining("METADATA_ROUTE_NATIVE_UNAVAILABLE");
            when(version.status()).thenReturn(ReportVersionStatus.SEALED);
            assertThatThrownBy(() -> adapter.verifyPinned(access, reference)).hasMessageContaining("METADATA_ROUTE_NATIVE_UNAVAILABLE");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void nativeConfigurationAndInstalledBindingBothStayPinnedAndRejectDrift() {
        var caller = access(1L);
        var head = ReportDefinition.create(20L, 1L, "data", "Data", null, 21L, 3L, Instant.EPOCH).publish(21L, 3L, Instant.EPOCH);
        var report = mock(ReportVersion.class);
        when(report.id()).thenReturn(21L);
        when(report.appId()).thenReturn(1L);
        when(report.reportDefinitionId()).thenReturn(20L);
        when(report.status()).thenReturn(ReportVersionStatus.PUBLISHED);
        when(report.currentDefinitionContentDigest()).thenReturn("a".repeat(64));
        when(report.compiledPlanDigest()).thenReturn("b".repeat(64));
        var dependency = new io.saasforge.reporting.domain.plan.ReportDependency(
                io.saasforge.reporting.domain.plan.ReportDependencyType.BI_DATASET_VERSION, "41", 41L, "1", "c".repeat(64));
        var plan = mock(io.saasforge.reporting.domain.plan.CompiledReportPlan.class);
        when(plan.dependencies()).thenReturn(List.of(dependency));
        when(report.compiledPlan()).thenReturn(plan);
        when(definitions.findByCode(1L, "data")).thenReturn(Optional.of(head));
        when(definitions.findById(1L, 20L)).thenReturn(Optional.of(head));
        when(definitions.findByIdForUpdate(1L, 20L)).thenReturn(Optional.of(head));
        when(versions.findById(1L, 21L)).thenReturn(Optional.of(report));
        when(dependencies.findByVersion(1L, 21L)).thenReturn(List.of(dependency));
        var dataset = mock(io.saasforge.bi.domain.dataset.BiDatasetVersion.class);
        when(dataset.datasetId()).thenReturn(40L);
        when(dataset.versionId()).thenReturn(41L);
        when(dataset.contentDigest()).thenReturn("c".repeat(64));
        when(dataset.exchangeQueryVersionId()).thenReturn(51L);
        when(dataset.exchangeQueryDigest()).thenReturn("d".repeat(64));
        when(dataset.exchangeDataSourceVersionId()).thenReturn(61L);
        when(dataset.exchangeDataSourceDigest()).thenReturn("e".repeat(64));
        var datasetHead = mock(io.saasforge.bi.domain.dataset.BiDataset.class);
        when(datasetHead.id()).thenReturn(40L);
        when(datasetHead.code()).thenReturn("data");
        when(datasets.findPinnedAggregate(1L, 41L)).thenReturn(Optional.of(dataset));
        when(datasets.find(1L, 40L)).thenReturn(Optional.of(datasetHead));
        when(datasets.lock(1L, 40L)).thenReturn(Optional.of(datasetHead));
        var contract = mock(io.saasforge.reporting.application.port.ReportDatasetContract.class);
        when(contract.contentDigest()).thenReturn("c".repeat(64));
        when(contract.revisionNo()).thenReturn(1);
        when(biRead.verifyDatasetVersionForExecution(caller.securityContext(), 41L)).thenReturn(contract);
        var stamp = mock(io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.class);
        when(queryRead.resolveExecutionStamp(caller.securityContext(), 51L)).thenReturn(stamp);
        when(stamp.queryId()).thenReturn(50L);
        when(stamp.queryVersionId()).thenReturn(51L);
        when(stamp.queryVersionDigest()).thenReturn("d".repeat(64));
        when(stamp.dataSourceVersionId()).thenReturn(61L);
        when(stamp.dataSourceVersionDigest()).thenReturn("e".repeat(64));
        when(stamp.configRevisionId()).thenReturn(null);
        var queryHead = mock(io.saasforge.dataexchange.domain.query.ExchangeQuery.class);
        when(queryHead.queryCode()).thenReturn("query");
        when(queries.findAppShared(1L, 50L)).thenReturn(Optional.of(queryHead));
        when(queries.lockPlatform(1L, 50L)).thenReturn(Optional.of(queryHead));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var nativeReference=adapter.capture(caller,"data");
            assertThat(nativeReference.dependencySnapshot().getLast().dataSourceVersionId()).isEqualTo(61L);
            assertThat(nativeReference.dependencySnapshot().getLast().configRevisionId()).isNull();
            assertThat(nativeReference.dependencySnapshot().getLast().configurationOrigin()).isEqualTo(ReportNativeRouteSnapshot.ConfigurationOrigin.NATIVE_VERSION);
            assertThat(nativeReference.dependencySnapshot().getLast().dataSourceDigest()).isEqualTo("e".repeat(64));
            adapter.verifyPinned(caller,nativeReference);
            when(stamp.configRevisionId()).thenReturn(71L);
            when(stamp.bindingDigest()).thenReturn("f".repeat(64));
            assertThatThrownBy(()->adapter.verifyPinned(caller,nativeReference)).hasMessageContaining("METADATA_ROUTE_NATIVE_CHANGED");
            var reference = adapter.capture(caller, "data");
            assertThat(reference.dependencySnapshot()).hasSize(2);
            assertThat(reference.dependencySnapshot().getLast().configRevisionId()).isEqualTo(71L);
            when(queryHead.stateVersion()).thenReturn(1L);
            adapter.verifyPinned(caller, reference);
            assertThatThrownBy(() -> adapter.verify(caller, "data", reference, true)).hasMessageContaining("METADATA_ROUTE_NATIVE_CHANGED");
            when(queryRead.resolveExecutionStamp(caller.securityContext(), 51L)).thenThrow(new SecurityException("revoked grant"));
            assertThatThrownBy(() -> adapter.verifyPinned(caller, reference)).isInstanceOf(SecurityException.class);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    private static ReleaseAccess access(Long appId) {
        var context = new SecurityContext(new TenantContext(7L, "tenant", "INTERNAL", "Tenant", 1L),
                new AppContext(appId, "app", "App", 1L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 3L, "user", "INTERNAL"),
                Set.of(), Set.of("report:execution:run"), List.of(), "trace");
        return new ReleaseAccess(appId, "app", 7L, new ReleaseActor(PrincipalType.SYS_USER, 3L, null), context);
    }
}
