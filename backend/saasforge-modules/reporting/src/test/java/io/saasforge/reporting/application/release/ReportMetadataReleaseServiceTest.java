package io.saasforge.reporting.application.release;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDatasetBinding;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportMetadataReleaseServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);

    private static final Instant NOW = Instant.parse("2026-09-22T07:00:00Z");
    private static final String DEFINITION_DIGEST = "a".repeat(64);
    private static final String PLAN_DIGEST = "b".repeat(64);
    private static final String DATASET_DIGEST = "c".repeat(64);
    private static final ReportMetadataReleaseService.CompilerContract COMPILER_CONTRACT =
            new ReportMetadataReleaseService.CompilerContract("report-compiler-v1", 1);

    private final ReportDefinitionRepository definitions = mock(ReportDefinitionRepository.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final ReportVersionDependencyRepository dependencies =
            mock(ReportVersionDependencyRepository.class);
    private final ReportBiReadPort bi = mock(ReportBiReadPort.class);
    private final ReportReleaseAccessPort releaseAccess = mock(ReportReleaseAccessPort.class);
    private final ReportCompiler compiler = mock(ReportCompiler.class);
    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final AtomicLong ids = new AtomicLong(900L);
    private ReportMetadataReleaseService service;

    @BeforeEach
    void setUp() {
        service = new ReportMetadataReleaseService(
                definitions, versions, dependencies, bi, releaseAccess, compiler,
                canonicalJson, new ReportDigestService(), Clock.fixed(NOW, ZoneOffset.UTC),
                ids::incrementAndGet, new DirectTransactions());
    }

    @Test
    void exportVerifiesPinnedDatasetAgainstThePublishedDependencySnapshot() {
        ReportDefinitionPayload payload = payloadWithDataset(101L);
        ReportDependency dataset = new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "sales", 101L, "3", DATASET_DIGEST);
        ReportVersion published = publishedVersion(payload, List.of(dataset));
        when(versions.findById(1L, 201L)).thenReturn(Optional.of(published));
        when(definitions.findById(1L, 20L)).thenReturn(Optional.of(definition(20L, true)));
        // The persistence schema stores a BI dependency by version ID and cannot retain the binding alias.
        when(dependencies.findByVersion(1L, 201L)).thenReturn(List.of(new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "101", 101L, "3", DATASET_DIGEST)));
        when(bi.verifyDatasetVersionForExecution(context(1L), 101L)).thenReturn(datasetContract());

        ReportMetadataReleaseService.ExportedReport exported = service.export(context(1L), 201L);
        ReportDefinitionPayload pinned = canonicalJson.readDefinition(
                canonicalJson.readTree(exported.payloadJson()));

        assertThat(exported.parent().code()).isEqualTo("monthly_sales");
        assertThat(exported.compilerContract()).isEqualTo(
                new ReportMetadataReleaseService.CompilerContract("report-compiler-v1", 1));
        assertThat(pinned.datasets().getFirst().datasetVersionId()).isEqualTo(101L);
        assertThat(exported.dependencies()).containsExactly(dataset);
    }

    private static io.saasforge.metadata.installation.NativeInstallationReference preparation() {
        return new io.saasforge.metadata.installation.NativeInstallationReference(701L, 3, "a".repeat(64));
    }

    @Test
    void verifiesOnlyTheExactOwnedPreparationPlanAndMaterial() {
        var compiled = compilation(List.of());
        var prepared = ReportVersion.sealed(601L, 1L, 501L, 4, payloadWithDataset(901L),
                compiled.definitionContentDigest(), compiled, "f".repeat(64), 31L, NOW);
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L, 3, "a".repeat(64));
        when(versions.findPrepared(1L, reference, 601L)).thenReturn(Optional.of(prepared));

        assertThat(service.verifyPrepared(context(1L), reference, 601L)).isEqualTo(prepared);
        assertThatThrownBy(() -> service.verifyPrepared(context(1L),
                new io.saasforge.metadata.installation.NativeInstallationReference(701L, 4, reference.materialDigest()), 601L))
                .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
        assertThatThrownBy(() -> service.verifyPrepared(context(1L),
                new io.saasforge.metadata.installation.NativeInstallationReference(701L, 3, "b".repeat(64)), 601L))
                .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
        assertThatThrownBy(() -> service.verifyPrepared(context(2L), reference, 601L))
                .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
        org.mockito.Mockito.verifyNoInteractions(releaseAccess);
    }

    @Test
    void sealsCompiledReportWithoutChangingStableVersionPointers() {
        ReportDefinitionPayload payload = payloadWithDataset(901L);
        ReportDefinition target = definition(501L, false);
        ReportCompilationResult compilation = compilation(List.of());
        when(compiler.compileForInstallation(context(1L), payload, 701L)).thenReturn(compilation);
        when(definitions.findByCodeForUpdate(1L, "monthly_sales"))
                .thenReturn(Optional.empty(), Optional.of(target));
        when(versions.nextRevisionNo(1L, 501L)).thenReturn(4);

        ReportVersion sealed = service.seal(
                context(1L), new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", true), payload, preparation(), "report:monthly_sales",
                COMPILER_CONTRACT, List.of(), TEST_EXECUTION_FENCE);

        assertThat(sealed.status()).isEqualTo(ReportVersionStatus.SEALED);
        assertThat(sealed.revisionNo()).isEqualTo(4);
        assertThat(sealed.installedDigest()).matches("[0-9a-f]{64}");
        assertThat(target.currentDraftVersionId()).isNull();
        assertThat(target.currentPublishedVersionId()).isNull();
        var persistenceOrder = inOrder(versions, dependencies);
        persistenceOrder.verify(versions).insertSealed(sealed);
        persistenceOrder.verify(dependencies).insertSealedDependencies(sealed, List.of(), NOW);
        persistenceOrder.verify(versions).recordSeal(sealed, preparation(), "report:monthly_sales",
                new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", true));
    }

    @Test
    void retryReusesTheOwnedSealWithoutCreatingAnotherReportVersion() {
        var payload = payloadWithDataset(901L);
        var target = definition(501L,false);
        var compiled = compilation(List.of());
        when(compiler.compileForInstallation(context(1L),payload,701L)).thenReturn(compiled);
        when(definitions.findByCodeForUpdate(1L,"monthly_sales")).thenReturn(Optional.of(target));
        when(versions.nextRevisionNo(1L,501L)).thenReturn(4);
        var first = service.seal(context(1L),new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", true),payload,preparation(),"material-1",COMPILER_CONTRACT,List.of(), TEST_EXECUTION_FENCE);
        when(versions.findInstalledByStep(1L,preparation(),"material-1")).thenReturn(Optional.of(first));
        assertThat(service.seal(context(1L),new ReportMetadataReleaseService.ParentContent("monthly_sales", "月度销售", "资源说明", true),payload,preparation(),"material-1",COMPILER_CONTRACT,List.of(), TEST_EXECUTION_FENCE)).isEqualTo(first);
        verify(versions,org.mockito.Mockito.times(1)).insertSealed(any());
        assertThat(service.verifyCandidate(context(1L),preparation(),"material-1",first.id())).isEqualTo(first);
        assertThatThrownBy(() -> service.verifyCandidate(context(1L),preparation(),"different-material",first.id()))
                .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
        assertThatThrownBy(() -> service.verifyCandidate(context(2L),preparation(),"material-1",first.id()))
                .hasMessage("REPORT_RELEASE_CANDIDATE_SUBJECT_CHANGED");
        org.mockito.Mockito.verifyNoInteractions(releaseAccess);
    }

    @Test
    void acceptsTargetLocalBiIdentityChangesButRejectsSemanticDependencyDrift() {
        ReportDefinitionPayload payload = payloadWithDataset(901L);
        ReportDependency source = new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "sales", 101L, "3", DATASET_DIGEST);
        ReportDependency target = new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "sales", 901L, "8", "d".repeat(64));
        ReportCompilationResult targetCompilation = compilation(List.of(target));
        when(compiler.compileForInstallation(context(1L), payload, 701L))
                .thenReturn(targetCompilation);

        assertThat(service.validateInstallation(
                context(1L), payload, 701L, COMPILER_CONTRACT, List.of(source)).valid()).isTrue();

        ReportDependency wrongBinding = new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "expenses", 901L, "8", "d".repeat(64));
        ReportCompilationResult wrongBindingCompilation = compilation(List.of(wrongBinding));
        when(compiler.compileForInstallation(context(1L), payload, 701L))
                .thenReturn(wrongBindingCompilation);

        assertThatThrownBy(() -> service.validateInstallation(
                context(1L), payload, 701L, COMPILER_CONTRACT, List.of(source)))
                .hasMessage("REPORT_RELEASE_DEPENDENCY_CONTRACT_MISMATCH");
    }

    @Test
    void rejectsFunctionContractDriftAndCrossAppLookup() {
        ReportDefinitionPayload payload = payloadWithDataset(901L);
        ReportDependency source = new ReportDependency(
                ReportDependencyType.REPORT_FUNCTION, "round", null, "v1", DATASET_DIGEST);
        ReportDependency drifted = new ReportDependency(
                ReportDependencyType.REPORT_FUNCTION, "round", null, "v1", "d".repeat(64));
        ReportCompilationResult driftedCompilation = compilation(List.of(drifted));
        when(compiler.compileForInstallation(context(1L), payload, 701L))
                .thenReturn(driftedCompilation);

        assertThatThrownBy(() -> service.validateInstallation(
                context(1L), payload, 701L, COMPILER_CONTRACT, List.of(source)))
                .hasMessage("REPORT_RELEASE_DEPENDENCY_CONTRACT_MISMATCH");

        when(versions.findById(2L, 201L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.export(context(2L), 201L))
                .hasMessage("REPORT_RELEASE_VERSION_UNAVAILABLE");
    }

    @Test
    void rejectsTargetCompilerContractDrift() {
        ReportDefinitionPayload payload = payloadWithDataset(901L);
        ReportCompilationResult targetCompilation = compilation(
                List.of(), "report-compiler-v2", 2);
        when(compiler.compileForInstallation(context(1L), payload, 701L))
                .thenReturn(targetCompilation);

        assertThatThrownBy(() -> service.validateInstallation(
                context(1L), payload, 701L,
                new ReportMetadataReleaseService.CompilerContract("report-compiler-v1", 1),
                List.of()))
                .hasMessage("REPORT_RELEASE_COMPILER_CONTRACT_MISMATCH");
    }

    private static ReportVersion publishedVersion(
            ReportDefinitionPayload payload,
            List<ReportDependency> dependencies
    ) {
        ReportVersion draft = ReportVersion.draft(
                201L, 1L, 20L, 7, payload, DEFINITION_DIGEST, 701L, NOW.minusSeconds(2));
        return draft.withValidation(compilation(dependencies), 701L, NOW.minusSeconds(1))
                .publish(701L, NOW);
    }

    private static ReportCompilationResult compilation(List<ReportDependency> dependencies) {
        return compilation(dependencies, "report-compiler-v1", 1);
    }

    private static ReportCompilationResult compilation(
            List<ReportDependency> dependencies,
            String compilerVersion,
            int schemaVersion
    ) {
        CompiledReportPlan plan = mock(CompiledReportPlan.class);
        when(plan.compilerVersion()).thenReturn(compilerVersion);
        when(plan.schemaVersion()).thenReturn(schemaVersion);
        when(plan.definitionContentDigest()).thenReturn(DEFINITION_DIGEST);
        when(plan.compiledPlanDigest()).thenReturn(PLAN_DIGEST);
        return new ReportCompilationResult(
                plan, DEFINITION_DIGEST, PLAN_DIGEST, dependencies, List.of());
    }

    private static ReportDatasetContract datasetContract() {
        return new ReportDatasetContract(
                10L, "SALES", "Sales", 101L, 3, DATASET_DIGEST, 100,
                List.of(), List.of(new ReportDatasetFieldContract("amount", ReportValueType.NUMBER)));
    }

    private static ReportDefinitionPayload payloadWithDataset(Long datasetVersionId) {
        return new ReportDefinitionPayload(
                1, "Monthly sales", List.of(),
                List.of(new ReportDatasetBinding(
                        "sales", datasetVersionId, Map.of(), List.of("amount"),
                        List.of(), Set.of(), 100)),
                new ReportWorkbook(List.of()), List.of(), ReportPresentation.workbook(),
                java.time.ZoneId.of("UTC"), java.util.Locale.ROOT);
    }

    private static ReportDefinition definition(Long id, boolean enabled) {
        return new ReportDefinition(
                id, 1L, "monthly_sales", "Monthly sales", null, enabled,
                null, enabled ? 201L : null, 701L, 701L, 0, NOW, NOW,
                enabled ? null : NOW);
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(9L, "tenant", "ADMIN", "Tenant", appId),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Admin", "INTERNAL"),
                Set.of("report:manage"), Set.of(), List.of(), "trace-report-release");
    }

    private static final class DirectTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(mock(TransactionStatus.class));
        }
    }
}
