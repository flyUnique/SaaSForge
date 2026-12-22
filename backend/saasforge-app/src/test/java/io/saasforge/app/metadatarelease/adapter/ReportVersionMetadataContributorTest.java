package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportVersionMetadataContributorTest {

    private static final String SOURCE_DIGEST = "c".repeat(64);
    private static final String INSTALLED_DIGEST = "d".repeat(64);

    @Test
    void roundTripsPortableReferencesAndInstallsOnlyTargetVersionIds() {
        ReportMetadataReleaseService releases = mock(ReportMetadataReleaseService.class);
        BiDatasetMetadataContributor datasets = mock(BiDatasetMetadataContributor.class);
        BiMetricMetadataContributor metrics = mock(BiMetricMetadataContributor.class);
        PortableArtifactJson portableJson = new PortableArtifactJson();
        ReportCanonicalJson reportJson = new ReportCanonicalJson();
        ReportVersionMetadataContributor contributor = new ReportVersionMetadataContributor(
                releases,
                new ReportPortableReferenceCodec(reportJson),
                reportJson,
                datasets,
                metrics,
                new ReportFrontendCapabilityCatalog(new tools.jackson.databind.json.JsonMapper(), portableJson),
                new ReportRendererCatalog(List.of()),
                portableJson,
                new tools.jackson.databind.json.JsonMapper(),java.time.Clock.systemUTC());

        var authorization = mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class);
        ReleaseAccess originalAccess = access();
        ReleaseAccess access = originalAccess.withExecutionFence(lock -> authorization.requireCurrent(originalAccess, "report:publish"));
        ArtifactKey reportKey = new ArtifactKey(
                ReportVersionMetadataContributor.RESOURCE_TYPE,
                "APP", access.appCode(), null, "monthly_sales");
        ArtifactKey datasetKey = new ArtifactKey(
                BiDatasetMetadataContributor.RESOURCE_TYPE,
                "APP", access.appCode(), null, "SALES");
        PortableArtifact datasetArtifact = artifact(
                portableJson, datasetKey, "source.test", "3");
        when(datasets.exportIdentity(access, datasetKey, "source.test", 3))
                .thenReturn(datasetArtifact);

        ReportDependency sourceDependency = new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION,
                "sales", 101L, "3", SOURCE_DIGEST);
        when(releases.export(access.securityContext(), 201L)).thenReturn(
                new ReportMetadataReleaseService.ExportedReport(
                        new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", true), 7,
                        reportJson.write(payload(101L)),
                        new ReportMetadataReleaseService.CompilerContract(
                                "report-compiler-v1", 1),
                        List.of(sourceDependency),
                        Map.of(new ReportPortableReferenceCodec.ReferenceKey(
                                        ReportPortableReferenceCodec.DATASET_RESOURCE_TYPE, 101L),
                                new ReportMetadataReleaseService.PortableDependency(
                                        ReportPortableReferenceCodec.DATASET_RESOURCE_TYPE,
                                        "SALES", 3, 101L, SOURCE_DIGEST))));

        PortableArtifact report = contributor.export(
                access, new ExportRequest(reportKey, 201L, "source.test"));
        assertThat(report.dependencies()).containsExactly(datasetArtifact.ref());
        assertThat(report.payloadJson()).doesNotContain("\"datasetVersionId\":101");

        InstalledArtifact installedDataset = io.saasforge.app.metadatarelease.PreparationTestData.installed(access.appId(),701L,1,
                datasetArtifact.ref(), 801L, 901L, INSTALLED_DIGEST);
        InstallScope scope = new InstallScope(access, 701L, 1L);
        MetadataValidationInput input = new MetadataValidationInput(
                report, Map.of(datasetArtifact.ref(), installedDataset), Map.of(
                        "warehouse", new BindingSnapshot(301L, 1, "warehouse", new io.saasforge.metadatarelease.core.model.ResolvedBinding(new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(401L, Long.valueOf("501")), "501", "e".repeat(64)), "e".repeat(64)),
                        "other-query", new BindingSnapshot(302L, 1, "other-query", new io.saasforge.metadatarelease.core.model.ResolvedBinding(new io.saasforge.metadatarelease.core.model.BindingValue.DataSource(402L, Long.valueOf("502")), "502", "f".repeat(64)), "f".repeat(64))));

        assertThat(contributor.validate(scope, input).valid()).isTrue();
        assertThat(contributor.validate(scope, new MetadataValidationInput(report, Map.of(), input.bindings())).issues())
                .extracting(issue -> issue.code()).containsExactly("REPORT_RELEASE_INPUT_SET_MISMATCH");
        List<EnvironmentRequirement> reportRequirements = List.of(
                new EnvironmentRequirement("warehouse", "EXCHANGE_DATA_SOURCE", "{}", "e".repeat(64)));
        ArtifactRef original = report.ref();
        PortableArtifact unsupported = new PortableArtifact(new ArtifactRef(original.key(), original.originDomain(),
                original.version(), portableJson.artifactDigest(original.key(), original.originDomain(),
                original.version(), report.schemaVersion(), report.payloadJson(), report.dependencies(),
                reportRequirements, report.capabilities(), java.util.List.of())), report.schemaVersion(), report.payloadJson(),
                report.dependencies(), reportRequirements, report.capabilities(), java.util.List.of());
        assertThat(contributor.validate(scope, new MetadataValidationInput(unsupported, input.dependencies(), input.bindings())).issues())
                .extracting(issue -> issue.code()).containsExactly("REPORT_RELEASE_INPUT_SET_MISMATCH");
        ArgumentCaptor<ReportDefinitionPayload> payload =
                ArgumentCaptor.forClass(ReportDefinitionPayload.class);
        ArgumentCaptor<ReportMetadataReleaseService.CompilerContract> compilerContract =
                ArgumentCaptor.forClass(ReportMetadataReleaseService.CompilerContract.class);
        verify(releases).validateInstallation(
                any(), payload.capture(), anyLong(),
                compilerContract.capture(), anyList());
        assertThat(payload.getValue().datasets().getFirst().datasetVersionId())
                .isEqualTo(901L);
        assertThat(compilerContract.getValue()).isEqualTo(
                new ReportMetadataReleaseService.CompilerContract("report-compiler-v1", 1));

        ReportVersion sealed = mock(ReportVersion.class);
        when(sealed.reportDefinitionId()).thenReturn(501L);
        when(sealed.id()).thenReturn(601L);
        when(sealed.installedDigest()).thenReturn(INSTALLED_DIGEST);
        when(releases.seal(any(), any(), any(), any(io.saasforge.metadata.installation.NativeInstallationReference.class), anyString(),
                any(ReportMetadataReleaseService.CompilerContract.class), anyList(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class)))
                .thenReturn(sealed);

        when(releases.verifyPrepared(any(),any(io.saasforge.metadata.installation.NativeInstallationReference.class),anyLong())).thenReturn(sealed);
        var preparedReport = contributor.prepare(scope,io.saasforge.app.metadatarelease.PreparationTestData.input(scope,input,java.time.Clock.systemUTC()));
        verify(releases).seal(any(), any(), any(), any(io.saasforge.metadata.installation.NativeInstallationReference.class),
                anyString(), any(ReportMetadataReleaseService.CompilerContract.class), anyList(),
                org.mockito.ArgumentMatchers.same(access.requireExecutionFence()));
        InstalledArtifact installedReport = new InstalledArtifact(preparedReport.reference());
        assertThat(installedReport.localResourceId()).isEqualTo(501L);
        assertThat(installedReport.localVersionId()).isEqualTo(601L);
        assertThat(preparedReport.candidate().contentDigest()).isEqualTo(INSTALLED_DIGEST);

        when(releases.verifyPrepared(any(),any(io.saasforge.metadata.installation.NativeInstallationReference.class),anyLong())).thenReturn(sealed);
        contributor.verify(scope,preparedReport);
        verify(releases,org.mockito.Mockito.atLeastOnce()).verifyPrepared(access.securityContext(),new io.saasforge.metadata.installation.NativeInstallationReference(701L,scope.planRevision(),preparedReport.material().materialDigest()),601L);
    }

    private static PortableArtifact artifact(
            PortableArtifactJson portableJson,
            ArtifactKey key,
            String originDomain,
            String version
    ) {
        String payload = "{}";
        String digest = portableJson.artifactDigest(
                key, originDomain, version, 1, payload, List.of(), List.of(), List.of(), java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, originDomain, version, digest),
                1, payload, List.of(), List.of(), List.of(), java.util.List.of());
    }

    private static ReportDefinitionPayload payload(Long datasetVersionId) {
        return new ReportDefinitionPayload(
                1,
                "Monthly sales",
                List.of(),
                List.of(new ReportDatasetBinding("sales", datasetVersionId, Map.of(), List.of("amount"), List.of(), Set.of(), 100)),
                new ReportWorkbook(List.of()),
                List.of(),
                ReportPresentation.workbook(),
                ZoneId.of("UTC"),
                Locale.ROOT);
    }

    private static ReleaseAccess access() {
        SecurityContext context = new SecurityContext(
                new TenantContext(9L, "tenant", "ADMIN", "Tenant", 1L),
                new AppContext(1L, "app-1", "App 1", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Admin", "INTERNAL"),
                Set.of("report:manage"), Set.of(), List.of(), "trace-report-release");
        return new ReleaseAccess(
                1L, "app-1", 9L,
                new ReleaseActor(PrincipalType.SYS_USER, 701L, null), context);
    }
}
