package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import java.util.Map;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportDatasetReleaseAdapterTest {

    @Test
    void nativeBindingUsesItsOwnSnapshotAndCannotRequestAnUnrelatedDataset() {
        var routes = mock(RouteService.class);
        var installations = mock(ReleaseInstallationRepository.class);
        var identity = new MetadataIdentity(MetadataScope.APP,11L,"REPORT_VERSION","report");
        var exact = new RouteModels.ExactVersion(RouteModels.VersionReference.nativeVersion("81"),"1","a".repeat(64),
                List.of(new RouteModels.Dependency(new MetadataIdentity(MetadataScope.APP,11L,"BI_DATASET_VERSION","dataset"),"91","1","d".repeat(64))),Map.of(),Map.of());
        when(routes.binding(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(101L))).thenReturn(binding(101L,11L,21L,identity,exact));
        var adapter = new ReportDatasetReleaseAdapter(routes, installations, new ReleaseAdmissionService(installations), mock(BiDatasetRepository.class));
        assertThat(adapter.resolve(context(11L, 21L), 101L, 91L)).isEqualTo(ReportDatasetReleasePort.DatasetBinding.local(91L, "d".repeat(64)));
        assertThatThrownBy(() -> adapter.resolve(context(11L, 21L), 101L, 92L)).hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
        org.mockito.Mockito.verifyNoInteractions(installations);
    }

    @Test
    void rechecksExecutionPermissionAndRejectsApiKeyContexts() {
        Fixture fixture = ready();
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 21L, Set.of(),
                AuthenticationMethod.BEARER), 101L, 91L)).hasMessage("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 21L,
                Set.of(ReportingPermissionCodes.EXECUTION_RUN), AuthenticationMethod.API_KEY), 101L, 91L))
                .hasMessage("REPORT_FORBIDDEN");
    }

    @Test
    void resolvesAcceptedInstallationWithoutConsultingMutableEnvironmentBindingsForTwoApps() {
        Fixture fixture = new Fixture();
        fixture.install(11L, 21L, 101L, 501L, 601L, 801L);
        fixture.install(12L, 22L, 102L, 502L, 602L, 802L);
        assertThat(fixture.adapter.resolve(context(11L, 21L), 101L, 91L))
                .isEqualTo(new ReportDatasetReleasePort.DatasetBinding(501L, fixture.installations.findInstalled(11L, 501L).getFirst().installedDigest()));
        assertThat(fixture.adapter.resolve(context(12L, 22L), 102L, 91L))
                .isEqualTo(new ReportDatasetReleasePort.DatasetBinding(502L, fixture.installations.findInstalled(12L, 502L).getFirst().installedDigest()));
        org.mockito.Mockito.verifyNoInteractions(fixture.bindings, fixture.queries);
    }

    @Test
    void cannotReuseAnotherAppOrTenantsReportBinding() {
        Fixture fixture = new Fixture();
        fixture.install(11L, 21L, 101L, 501L, 601L, 801L);
        assertThatThrownBy(() -> fixture.adapter.resolve(context(12L, 21L), 101L, 91L))
                .hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 22L), 101L, 91L))
                .hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
    }

    @Test
    void rejectsQueryFromADifferentPreparedPlan() {
        Fixture fixture = ready();
        var dataset = fixture.installations.findInstalled(11L,501L).getFirst();
        var differentPlan = io.saasforge.app.metadatarelease.PreparationTestData.installed(11L,501L,3,
                new ArtifactRef(new ArtifactKey("EXCHANGE_QUERY_VERSION","APP","app-11",null,"query"),"reporting","1","b".repeat(64)),40L,41L,"e".repeat(64));
        when(fixture.installations.findInstalled(11L,501L)).thenReturn(List.of(dataset,differentPlan));
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L,21L),101L,91L)).hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
    }

    @Test
    void rejectsQueryOutsideTheAcceptedInstallationMapping() {
        Fixture fixture = ready();
        var dataset = fixture.installations.findInstalled(11L, 501L).getFirst();
        when(fixture.installations.findInstalled(11L, 501L)).thenReturn(List.of(dataset));
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 21L), 101L, 91L))
                .hasMessage("REPORT_RELEASE_DATASET_UNAVAILABLE");
    }

    @Test
    void revokedDatasetAdmissionFailsBeforeAnyCachedDataCanBeUsed() {
        Fixture fixture = ready();
        when(fixture.installations.findAdmission(11L, 501L, "BI_DATASET_VERSION", 91L))
                .thenReturn(Optional.of(new ReleaseInstallationRepository.AdmissionRecord(
                        501L, 21L, 2, 2, InstallationState.READY, "BI_DATASET_VERSION", 91L, true, false)));
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 21L), 101L, 91L))
                .hasMessage("METADATA_RELEASE_RESOURCE_REVOKED");
    }

    @Test
    void rejectsRevokedQueryAdmissionBeforeReturningRuntimeBinding() {
        Fixture fixture = ready();
        when(fixture.installations.findAdmission(11L, 501L, "EXCHANGE_QUERY_VERSION", 41L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> fixture.adapter.resolve(context(11L, 21L), 101L, 91L))
                .hasMessage("METADATA_RELEASE_RESOURCE_NOT_INSTALLED");
    }

    private static RouteModels.Binding binding(Long id,Long app,Long tenant,MetadataIdentity identity,RouteModels.ExactVersion exact) {
        return new RouteModels.Binding(id,app,tenant,"test","request","a".repeat(64),"SYS_USER",7L,
                new RouteModels.Decision(identity,exact,2L,RouteModels.Mode.FOLLOW,"pilot","CANDIDATE",null),Instant.EPOCH);
    }

    private static Fixture ready() {
        Fixture fixture = new Fixture();
        fixture.install(11L, 21L, 101L, 501L, 601L, 801L);
        return fixture;
    }

    private static SecurityContext context(Long appId, Long tenantId) {
        return context(appId, tenantId, Set.of(ReportingPermissionCodes.EXECUTION_RUN),
                AuthenticationMethod.BEARER);
    }

    private static SecurityContext context(Long appId, Long tenantId, Set<String> permissions,
                                           AuthenticationMethod authentication) {
        return new SecurityContext(new TenantContext(tenantId, "tenant", "BUSINESS", "Tenant", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7L, "User", "INTERNAL"), Set.of(),
                permissions, List.of(), null, Set.of(), Set.of(),
                "release-test", authentication, null);
    }

    private static final class Fixture {
        private final RouteService routes = mock(RouteService.class);
        private final ReleaseInstallationRepository installations = mock(ReleaseInstallationRepository.class);
        private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
        private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        private final EnvironmentBindingRepository bindings = mock(EnvironmentBindingRepository.class);
        private final ReportDatasetReleaseAdapter adapter = new ReportDatasetReleaseAdapter(
                routes, installations, new ReleaseAdmissionService(installations), datasets);

        private void install(Long appId, Long tenantId, Long bindingId, Long installationId,
                             Long setId, Long environmentId) {
            var reportRoot = io.saasforge.app.metadatarelease.PreparationTestData.installed(appId,installationId,2,
                    new ArtifactRef(new ArtifactKey("REPORT_VERSION","APP","app-"+appId,null,"report"),"reporting","1","a".repeat(64)),80L,81L,"a".repeat(64));
            var identity = new MetadataIdentity(MetadataScope.APP,appId,"REPORT_VERSION","report");
            var exact = new RouteModels.ExactVersion(new RouteModels.VersionReference(RouteModels.Origin.PREPARED,"81",reportRoot.preparation()),"1",reportRoot.preparation().candidate().contentDigest(),List.of(),Map.of(),Map.of());
            when(routes.binding(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(bindingId))).thenAnswer(invocation -> {
                SecurityContext access=invocation.getArgument(0);
                if(!appId.equals(access.appId()) || !tenantId.equals(access.tenantId())) throw new IllegalStateException("REPORT_RELEASE_DATASET_UNAVAILABLE");
                return binding(bindingId,appId,tenantId,identity,exact);
            });
            when(installations.findAdmission(appId, installationId, "REPORT_VERSION", 81L))
                    .thenReturn(Optional.of(new ReleaseInstallationRepository.AdmissionRecord(
                            installationId, tenantId, 2, 2, InstallationState.READY, "REPORT_VERSION", 81L, true, true)));
            when(installations.findAdmission(appId, installationId, "BI_DATASET_VERSION", 91L))
                    .thenReturn(Optional.of(new ReleaseInstallationRepository.AdmissionRecord(
                            installationId, tenantId, 2, 2, InstallationState.READY, "BI_DATASET_VERSION", 91L, true, true)));
            BiDatasetVersion dataset = mock(BiDatasetVersion.class);
            when(dataset.exchangeQueryVersionId()).thenReturn(41L);
            when(dataset.exchangeDataSourceVersionId()).thenReturn(31L);
            when(datasets.findInstalledAggregate(appId, installationId, 91L)).thenReturn(Optional.of(dataset));
            when(installations.findInstalled(appId, installationId)).thenReturn(List.of(io.saasforge.app.metadatarelease.PreparationTestData.installed(appId,installationId,2,
                    new ArtifactRef(new ArtifactKey("BI_DATASET_VERSION", "APP", "app-" + appId, null, "dataset"),
                            "reporting", "1", "a".repeat(64)), 90L, 91L, "d".repeat(64)),
                    io.saasforge.app.metadatarelease.PreparationTestData.installed(appId,installationId,2,
                    new ArtifactRef(new ArtifactKey("EXCHANGE_QUERY_VERSION", "APP", "app-" + appId, null, "query"),
                            "reporting", "1", "b".repeat(64)), 40L, 41L, "e".repeat(64))));
            when(installations.findAdmission(appId, installationId, "EXCHANGE_QUERY_VERSION", 41L)).thenReturn(Optional.of(
                    new ReleaseInstallationRepository.AdmissionRecord(installationId, tenantId, 2, 2, InstallationState.READY,
                            "EXCHANGE_QUERY_VERSION", 41L, true, true)));
        }
    }
}
