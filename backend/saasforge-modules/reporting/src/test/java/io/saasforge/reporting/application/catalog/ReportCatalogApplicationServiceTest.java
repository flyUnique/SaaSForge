package io.saasforge.reporting.application.catalog;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.formula.ReportFunctionScope;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportCatalogApplicationServiceTest {

    private final ReportDefinitionApplicationService definitions = mock(ReportDefinitionApplicationService.class);
    private final ReportBiReadPort bi = mock(ReportBiReadPort.class);
    private final ReportingProperties properties = new ReportingProperties();
    private final ReportCatalogApplicationService service = new ReportCatalogApplicationService(
            new ReportAccessPolicy(), bi, BuiltInReportFunctions.createRegistry(), properties, definitions);
    private final SecurityContext context = context(1L, Set.of(ReportingPermissionCodes.DEFINITION_READ));

    @Test
    void datasetAndMetricCatalogsPreserveGovernedBiFiltering() {
        ReportCatalogPage<ReportDatasetContract> datasets = new ReportCatalogPage<>(List.of(), 0, 10, 20);
        ReportCatalogPage<ReportMetricContract> metrics = new ReportCatalogPage<>(List.of(), 0, 0, 20);
        when(bi.pagePublishedDatasets(context, "sales", 10, 20)).thenReturn(datasets);
        when(bi.pagePublishedMetrics(context, 300L, "amount", 0, 20)).thenReturn(metrics);

        assertThat(service.pageDatasets(context,
                new ReportCatalogApplicationService.DatasetCatalogQuery("sales", 10, 20))).isSameAs(datasets);
        assertThat(service.pageMetrics(context,
                new ReportCatalogApplicationService.MetricCatalogQuery(300L, "amount", 0, 20))).isSameAs(metrics);

        verify(bi).pagePublishedDatasets(context, "sales", 10, 20);
        verify(bi).pagePublishedMetrics(context, 300L, "amount", 0, 20);
    }

    @Test
    void datasetLookupOnlyResolvesTheRequestedPublishedVersionInTheCurrentApp() {
        for (long appId : List.of(1L, 2L)) {
            SecurityContext user = context(appId, Set.of(ReportingPermissionCodes.DEFINITION_READ));
            ReportDatasetContract contract = mock(ReportDatasetContract.class);
            when(bi.resolveDatasetForCompilation(user, 12L, ReportDependencyResolutionMode.INSPECT)).thenReturn(contract);
            assertThat(service.dataset(user, 12L)).isSameAs(contract);
        }
    }

    @Test
    void historicalMetadataRequiresTheExactSavedReferenceInTheCurrentApp() {
        ReportVersion version = mock(ReportVersion.class);
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        ReportDatasetBinding binding = mock(ReportDatasetBinding.class);
        when(binding.datasetVersionId()).thenReturn(12L);
        when(payload.datasets()).thenReturn(List.of(binding));
        when(version.payload()).thenReturn(payload);
        when(version.id()).thenReturn(3L);
        when(version.reportDefinitionId()).thenReturn(2L);
        when(version.appId()).thenReturn(1L);
        when(definitions.version(context, 2L, 3L)).thenReturn(version);
        SecurityContext other = context(7L, Set.of(ReportingPermissionCodes.DEFINITION_READ));
        when(definitions.version(other, 2L, 3L)).thenReturn(version);

        assertThatThrownBy(() -> service.boundDataset(context(1L, Set.of()), 2L, 3L, 12L))
                .isInstanceOf(ReportingRuntimeException.class);
        assertThatThrownBy(() -> service.boundDataset(other, 2L, 3L, 12L))
                .isInstanceOf(ReportingRuntimeException.class);
        assertThatThrownBy(() -> service.boundDataset(context, 2L, 3L, 13L))
                .isInstanceOf(ReportingRuntimeException.class);
        verifyNoInteractions(bi);

        ReportDatasetContract contract = mock(ReportDatasetContract.class);
        when(bi.resolveDatasetForCompilation(context, 12L, ReportDependencyResolutionMode.INSPECT_PINNED))
                .thenReturn(contract);
        assertThat(service.boundDataset(context, 2L, 3L, 12L)).isSameAs(contract);
    }

    @Test
    void datasetLookupRequiresCatalogPermissionBeforeResolvingTheVersion() {
        assertThatThrownBy(() -> service.dataset(context(1L, Set.of()), 12L))
                .isInstanceOf(ReportingRuntimeException.class);
        verifyNoInteractions(bi);
    }

    @Test
    void metricCatalogAllowsAnOmittedDatasetFilter() {
        ReportCatalogPage<ReportMetricContract> metrics = new ReportCatalogPage<>(List.of(), 0, 0, 20);
        when(bi.pagePublishedMetrics(context, null, "amount", 0, 20)).thenReturn(metrics);

        assertThat(service.pageMetrics(context,
                new ReportCatalogApplicationService.MetricCatalogQuery(null, "amount", 0, 20)))
                .isSameAs(metrics);

        verify(bi).pagePublishedMetrics(context, null, "amount", 0, 20);
    }

    @Test
    void functionCatalogExposesImmutableDeterministicContracts() {
        List<ReportCatalogApplicationService.FunctionCatalogEntry> functions = service.functions(context);

        assertThat(functions).anySatisfy(function -> {
            assertThat(function.name()).isEqualTo("ABS");
            assertThat(function.contractVersion()).isEqualTo("v1");
            assertThat(function.returnType()).isEqualTo(ReportValueType.NUMBER);
            assertThat(function.allowedScopes()).containsExactlyInAnyOrderElementsOf(
                    Set.copyOf(java.util.EnumSet.allOf(ReportFunctionScope.class)));
            assertThat(function.deterministic()).isTrue();
            assertThat(function.parameters()).isNotEmpty();
        });
        assertThatThrownByUnsupportedOperation(() -> functions.clear());
    }

    @Test
    void limitsExposeEffectiveConfiguredValuesAndUnchangeableHardMaxima() {
        properties.getLimits().setPreviewRowsPerDataset(100);
        properties.getLimits().setMaximumRepeatRows(500);

        ReportCatalogApplicationService.ReportLimitsCatalog limits = service.limits(context);

        assertThat(limits.previewRowsPerDataset()).isEqualTo(100);
        assertThat(limits.hardPreviewRowsPerDataset()).isEqualTo(5_000);
        assertThat(limits.maximumRepeatRows()).isEqualTo(500);
        assertThat(limits.hardMaximumRepeatRows()).isEqualTo(100_000);
    }

    private static void assertThatThrownByUnsupportedOperation(Runnable action) {
        org.assertj.core.api.Assertions.assertThatThrownBy(action::run)
                .isInstanceOf(RuntimeException.class);
    }

    private static SecurityContext context(long appId, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(9L, "admin", "ADMIN", "Admin", 0),
                new AppContext(appId, "app-" + appId, "Platform Console", 0), Set.of(9L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "Reporter", "INTERNAL"), Set.of(),
                permissions, List.of(), null, Set.of(), Set.of(),
                "trace-reporting", AuthenticationMethod.BEARER, 100L);
    }
}
