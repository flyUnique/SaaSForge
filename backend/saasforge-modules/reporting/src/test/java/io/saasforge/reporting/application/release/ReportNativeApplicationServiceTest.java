package io.saasforge.reporting.application.release;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDatasetFieldContract;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportPlanCache;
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
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportNativeApplicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-28T09:00:00Z");
    private final ReportDefinitionRepository definitions = mock(ReportDefinitionRepository.class);
    private final ReportVersionRepository versions = mock(ReportVersionRepository.class);
    private final ReportVersionDependencyRepository dependencies = mock(ReportVersionDependencyRepository.class);
    private final ReportMetadataReleaseService releases = mock(ReportMetadataReleaseService.class);
    private final ReportBiReadPort bi = mock(ReportBiReadPort.class);
    private final ReportCompiler compiler = mock(ReportCompiler.class);
    private final ReportPlanCache cache = mock(ReportPlanCache.class);
    private final io.saasforge.reporting.application.port.ReportNativePublicationRepository publications =
            mock(io.saasforge.reporting.application.port.ReportNativePublicationRepository.class);
    private final ReportCanonicalJson json = new ReportCanonicalJson();
    private final ReportDigestService digests = new ReportDigestService();
    private final Map<Long, ReportVersion> stored = new HashMap<>();
    private ReportDefinition definition;
    private ReportVersion sealed;
    private ReportNativeApplicationService service;

    private static io.saasforge.metadata.installation.NativeInstallationReference preparation() {
        return new io.saasforge.metadata.installation.NativeInstallationReference(700L, 1, "a".repeat(64));
    }

    @BeforeEach
    void setup() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        definition = ReportDefinition.create(501L, 2L, "SALES", "Sales", null, 801L, 701L, NOW);
        var payload = payload(111L);
        stored.put(801L, ReportVersion.draft(801L, 2L, 501L, 2, payload, digest(payload), 701L, NOW));
        sealed = ReportVersion.sealed(802L, 2L, 501L, 1, payload, digest(payload), compilation(payload),
                "d".repeat(64), 701L, NOW);
        when(definitions.findById(2L, 501L)).thenAnswer(i -> Optional.of(definition));
        when(definitions.findByIdForUpdate(2L, 501L)).thenAnswer(i -> Optional.of(definition));
        when(versions.findById(eq(2L), anyLong())).thenAnswer(i -> Optional.ofNullable(stored.get(i.getArgument(1))));
        when(versions.nextRevisionNo(2L, 501L)).thenReturn(3);
        when(releases.verifyPrepared(context(2L), preparation(), 802L)).thenReturn(sealed);
        when(releases.installedParent(context(2L), 700L, 802L)).thenReturn(
                new ReportMetadataReleaseService.ParentContent("SALES", "Sales", null, true));
        when(bi.verifyDatasetVersionForInstallation(context(2L), 700L, 111L, true)).thenReturn(
                new ReportDatasetContract(101L, "SALES", "Sales", 111L, 1, "c".repeat(64), 100,
                        List.of(), List.of(new ReportDatasetFieldContract("amount", ReportValueType.NUMBER))));
        when(compiler.compileForPublication(any(), any())).thenAnswer(i -> compilation(i.getArgument(1)));
        doAnswer(i -> { var v = (ReportVersion) i.getArgument(0); stored.put(v.id(), v); return null; })
                .when(versions).insert(any());
        doAnswer(i -> { definition = i.getArgument(0); return null; }).when(definitions).updateNativeHead(any(), anyLong());
        when(compiler.previewSelectedPublication(any(), any(), any())).thenAnswer(i -> compilation(i.getArgument(1)));
        when(compiler.compileSelectedPublication(any(), any(), any())).thenAnswer(i -> compilation(i.getArgument(1)));
        when(bi.resolveDatasetForCompilation(any(), anyLong(), any())).thenAnswer(i -> new ReportDatasetContract(
                101L, "SALES", "Sales", i.getArgument(1), 1, "c".repeat(64), 100,
                List.of(), List.of(new ReportDatasetFieldContract("amount", ReportValueType.NUMBER))));
        AtomicLong ids = new AtomicLong(900);
        service = new ReportNativeApplicationService(new ReportAccessPolicy(), definitions, versions, dependencies,
                releases, bi, publications, compiler, new ReportPortableReferenceCodec(json), json, digests, cache,
                Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet);
    }

    @AfterEach
    void clearTransaction() { TransactionSynchronizationManager.clear(); }

    @Test
    void reusePreviewCompilesTheRemappedDependencyWithoutPublishing() {
        assertThat(service.canReuse(context(2L), preparation(), 802L, nativeDependencies())).isFalse();
        verify(versions, never()).insert(any());
        service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false);
        assertThat(service.canReuse(context(2L), preparation(), 802L, nativeDependencies())).isTrue();
        assertThatThrownBy(() -> service.canReuse(context(2L), preparation(), 802L, List.of()))
                .hasMessage("REPORT_NATIVE_DEPENDENCY_UNRESOLVED");
    }

    @Test
    void currentReportPublicationRequiresExplicitReuseEvenWhenDigestMatches() {
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(),
                service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false);
        assertThatThrownBy(() -> service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(),
                applied.after(), ReportPublicationDisposition.CURRENT, null, false)).hasMessage("REPORT_NATIVE_REPLACEMENT_REQUIRED");
        var exact = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(),
                applied.after(), ReportPublicationDisposition.CURRENT, applied.version().id(), false);
        assertThat(exact.version()).isEqualTo(applied.version());
        assertThat(exact.after()).isEqualTo(applied.after());
    }

    @Test
    void absentNativeSelectionFactsCannotBeInterpretedAsPinnedProviderSelections() {
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(),
                service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false);
        var pinned = List.of(new ReportNativeApplicationService.NativeDependency("BI_DATASET_VERSION", 111L, 101L, 211L,
                "c".repeat(64), io.saasforge.reporting.application.compilation.ReportDependencySelections.Selection.PINNED));
        assertThatThrownBy(() -> service.finalizeInstallation(context(2L), preparation(), 802L, pinned,
                applied.after(), ReportPublicationDisposition.PINNED, applied.version().id(), false))
                .hasMessage("REPORT_NATIVE_REUSE_VERSION_CHANGED");
    }

    @Test
    void nativePublicationWithoutItsOwnedSelectionFactsCannotBeReusedAsAnAuthorPublication() {
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(),
                service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false);
        var value = applied.version();
        when(publications.find(2L, value.id())).thenReturn(Optional.of(new ReportNativePublication(
                2L, 700L, 1, "a".repeat(64), 501L, value.id(), 802L, value.currentDefinitionContentDigest(),
                value.compiledPlanDigest(), ReportPublicationDisposition.CURRENT, 701L, NOW)));
        assertThatThrownBy(() -> service.canReuse(context(2L), preparation(), 802L, nativeDependencies()))
                .hasMessage("REPORT_NATIVE_SELECTION_MISSING");
        assertThatThrownBy(() -> service.validatePublication(context(2L), value.id(), ReportPublicationDisposition.CURRENT))
                .hasMessage("REPORT_NATIVE_SELECTION_MISSING");
    }

    @Test
    void compilesNativeReferencesWithoutConsumingLocalDraft() {
        var before = service.inspect(context(2L), 501L);
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), before, ReportPublicationDisposition.CURRENT, null, false);
        assertThat(applied.version().status()).isEqualTo(ReportVersionStatus.PUBLISHED);
        assertThat(applied.version().payload().datasets().getFirst().datasetVersionId()).isEqualTo(211L);
        assertThat(applied.after().currentDraftVersionId()).isEqualTo(801L);
        assertThat(applied.after().draftDigest()).isEqualTo(before.draftDigest());
        assertThat(stored.get(801L).status()).isEqualTo(ReportVersionStatus.DRAFT);
        assertThat(sealed.installedDigest()).isEqualTo("d".repeat(64));
        assertThat(sealed.payload().datasets().getFirst().datasetVersionId()).isEqualTo(111L);
        verify(dependencies).insertPublishedDependencies(eq(applied.version()), eq(applied.version().versionNo()), any(), eq(NOW));
    }

    @Test
    void rejectsUnresolvedOrCrossAppDependency() {
        assertThatThrownBy(() -> service.finalizeInstallation(context(2L), preparation(), 802L, List.of(), service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false))
                .hasMessage("REPORT_NATIVE_DEPENDENCY_UNRESOLVED");
        assertThatThrownBy(() -> service.inspect(context(3L), 501L)).hasMessage("REPORT_NATIVE_UNAVAILABLE");
        verify(versions, never()).insert(any());
    }

    @Test
    void doesNotCacheUncommittedPlan() {
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), service.inspect(context(2L), 501L), ReportPublicationDisposition.CURRENT, null, false);
        verifyNoInteractions(cache);
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
        verify(cache).put(any(), eq(applied.version().compiledPlan()));
    }

    @Test
    void rejectsMissingOuterTransactionAndConcurrentDraftChange() {
        var before = service.inspect(context(2L), 501L);
        stored.put(801L, stored.get(801L).replaceDraft(payload(211L), digest(payload(211L)), 701L, NOW));
        assertThatThrownBy(() -> service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), before, ReportPublicationDisposition.CURRENT, null, false))
                .isInstanceOf(io.saasforge.error.ApplicationException.class).hasMessage("REPORT_NATIVE_HEAD_CHANGED");
        TransactionSynchronizationManager.setActualTransactionActive(false);
        assertThatThrownBy(() -> service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), before, ReportPublicationDisposition.CURRENT, null, false))
                .hasMessage("REPORT_NATIVE_TRANSACTION_REQUIRED");
    }

    @Test
    void installsAndRestoresCompleteParentPresentationWithoutReplacingDraft() {
        when(compiler.compileSelectedContent(any(), any(), any())).thenAnswer(i -> compilation(i.getArgument(1)));
        var before = service.inspect(context(2L), 501L);
        when(releases.installedParent(context(2L), 700L, 802L)).thenReturn(
                new ReportMetadataReleaseService.ParentContent("SALES", "新版资源名", "新版说明", false));
        var applied = service.finalizeInstallation(context(2L), preparation(), 802L, nativeDependencies(), before, ReportPublicationDisposition.CURRENT, null, false);
        assertThat(applied.after().name()).isEqualTo("新版资源名");
        assertThat(applied.after().description()).isEqualTo("新版说明");
        assertThat(applied.after().enabled()).isFalse();
        service.restore(context(2L), applied.after(), before);
        assertThat(service.inspect(context(2L), 501L).name()).isEqualTo("Sales");
        assertThat(service.inspect(context(2L), 501L).description()).isNull();
        assertThat(service.inspect(context(2L), 501L).currentDraftVersionId()).isEqualTo(801L);
    }

    private List<ReportNativeApplicationService.NativeDependency> nativeDependencies() {
        return List.of(new ReportNativeApplicationService.NativeDependency("BI_DATASET_VERSION", 111L, 101L, 211L, "c".repeat(64), io.saasforge.reporting.application.compilation.ReportDependencySelections.Selection.CURRENT));
    }

    private String digest(ReportDefinitionPayload payload) { return digests.definitionDigest(json.write(payload)); }

    private ReportCompilationResult compilation(ReportDefinitionPayload payload) {
        var plan = mock(CompiledReportPlan.class);
        when(plan.compilerVersion()).thenReturn("report-compiler-v1");
        when(plan.schemaVersion()).thenReturn(1);
        when(plan.definitionContentDigest()).thenReturn(digest(payload));
        when(plan.compiledPlanDigest()).thenReturn("b".repeat(64));
        return new ReportCompilationResult(plan, digest(payload), "b".repeat(64), List.of(new ReportDependency(
                ReportDependencyType.BI_DATASET_VERSION, "sales", payload.datasets().getFirst().datasetVersionId(), "1", "c".repeat(64))), List.of());
    }

    private ReportDefinitionPayload payload(Long datasetVersionId) {
        return new ReportDefinitionPayload(1, "Sales", List.of(), List.of(new ReportDatasetBinding("sales", datasetVersionId, Map.of(), List.of("amount"), List.of(), Set.of(), 100)),
                new ReportWorkbook(List.of()), List.of(), ReportPresentation.workbook(), ZoneId.of("UTC"), Locale.ROOT);
    }

    private SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(9L, "admin", "ADMIN", "Admin", 0),
                new AppContext(app, "app" + app, "App", 0), Set.of(9L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 701L, "Operator", "INTERNAL"), Set.of(),
                Set.of("report:definition:read", "report:definition:write", "report:definition:publish"),
                List.of(), null, Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 100L);
    }
}
