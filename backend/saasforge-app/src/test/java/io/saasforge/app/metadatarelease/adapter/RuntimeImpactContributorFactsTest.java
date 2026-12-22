package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.app.metadatarelease.MetadataApplicationTestData;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RuntimeImpactContributorFactsTest {
    @ParameterizedTest @ValueSource(longs = {1, 2})
    void dashboardUsesActualInstalledDisabledAndDefaultIntentAndRestoresThePriorState(long app) {
        var repository = mock(BiDashboardRepository.class);
        var contributor = new BiDashboardApplicationContributor(mock(BiDashboardInstallationService.class), mock(BiDatasetRepository.class),
                mock(BiSemanticRepository.class), mock(BiChartRepository.class), repository);
        var before = new BiDashboardInstallationService.Head(101L, 99L, 7L, "native", null, "a".repeat(64), true, true, 3);
        var plan = plan(app, "BI_DASHBOARD", before, Action.REPLACE);
        var content = mock(BiPortableContent.Dashboard.class);
        when(content.parent()).thenReturn(new BiPortableContent.Parent("RESOURCE", "installed", null, false));
        when(content.isDefault()).thenReturn(false);
        when(repository.findInstalledContent(app, 7L, 102L)).thenReturn(Optional.of(content));
        assertThat(contributor.runtimeImpact(access(app), plan)).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(true, false),
                new RuntimeImpact.Effect(RuntimeImpact.Field.DEFAULT_NAVIGATION, new RuntimeImpact.BooleanValue(true), new RuntimeImpact.BooleanValue(false))));
        verify(repository).findInstalledContent(app, 7L, 102L);
        var after = new BiDashboardInstallationService.Head(101L, 102L, 8L, "installed", null, "a".repeat(64), false, false, 3);
        var revert = revert(plan, after, 8L);
        assertThat(contributor.restoreRuntimeImpact(access(app), revert, Map.of(plan.source(), revert)))
                .isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(false, true), new RuntimeImpact.Effect(RuntimeImpact.Field.DEFAULT_NAVIGATION,
                        new RuntimeImpact.BooleanValue(false), new RuntimeImpact.BooleanValue(true))));
    }
    @ParameterizedTest @ValueSource(longs = {1, 2})
    void chartPinnedDoesNotReadOrApplyTheCandidateEnableFlag(long app) {
        var repository = mock(BiChartRepository.class);
        var contributor = new BiChartApplicationContributor(mock(BiChartInstallationService.class), mock(BiDatasetRepository.class),
                mock(BiSemanticRepository.class), repository);
        var before = new BiNativeApplicationService.Head(101L, 99L, 7L, "native", null, "a".repeat(64), false);
        var pinned = plan(app, "BI_CHART", before, Action.PUBLISH_PINNED);
        assertThat(contributor.runtimeImpact(access(app), pinned)).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(false, false)));
        verifyNoInteractions(repository);
        var content = mock(BiPortableContent.Chart.class);
        when(content.parent()).thenReturn(new BiPortableContent.Parent("RESOURCE", "installed", null, false));
        when(repository.findInstalledContent(app, 7L, 102L)).thenReturn(Optional.of(content));
        var enabledBefore = new BiNativeApplicationService.Head(101L, 99L, 7L, "native", null, "a".repeat(64), true);
        var current = plan(app, "BI_CHART", enabledBefore, Action.REPLACE);
        assertThat(contributor.runtimeImpact(access(app), current)).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(true, false)));
        var after = new BiNativeApplicationService.Head(101L, 102L, 8L, "installed", null, "a".repeat(64), false);
        var revert = revert(current, after, 8L);
        assertThat(contributor.restoreRuntimeImpact(access(app), revert, Map.of(current.source(), revert)))
                .isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(false, true)));
    }
    @ParameterizedTest @ValueSource(longs = {1, 2})
    void reportUsesSealedParentEnableIntentRatherThanAssumingPublicationEnablesIt(long app) {
        var releases = mock(ReportMetadataReleaseService.class);
        var contributor = new ReportApplicationContributor(mock(ReportNativeApplicationService.class), releases, mock(ReportDefinitionRepository.class),
                mock(BiMetadataReleaseService.class), mock(BiDatasetRepository.class), mock(BiSemanticRepository.class));
        var before = new ReportNativeApplicationService.Head(101L, 99L, null, 7L, "native", null, "a".repeat(64), true, null);
        var plan = plan(app, "REPORT_VERSION", before, Action.REPLACE);
        when(releases.installedParent(access(app).securityContext(), 7L, 102L)).thenReturn(new ReportMetadataReleaseService.ParentContent("resource", "installed", null, false));
        assertThat(contributor.runtimeImpact(access(app), plan)).isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(true, false)));
        var after = new ReportNativeApplicationService.Head(101L, 102L, null, 8L, "installed", null, "a".repeat(64), false, null);
        var revert = revert(plan, after, 8L);
        assertThat(contributor.restoreRuntimeImpact(access(app), revert, Map.of(plan.source(), revert)))
                .isEqualTo(RuntimeImpact.known(RuntimeImpact.enabled(false, true)));
    }
    private static ReleaseAccess access(long app) {
        var context = new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(9L, "tenant", "INTERNAL", "Tenant", 1L),
                new io.saasforge.security.AppContext(app, "app-" + app, "App", 1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 91L, "author", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of("bi:dashboard:publish", "bi:chart:publish", "reporting:definition:publish"), List.of(), "runtime-facts");
        return new ReleaseAccess(app, "app-" + app, 9L, new io.saasforge.metadatarelease.core.model.ReleaseActor(io.saasforge.security.PrincipalType.SYS_USER, 91L, null), context);
    }
    private static ItemPlan plan(long app, String type, Object nativeHead, Action action) {
        var prepared = MetadataApplicationTestData.prepared(app, 9, 7, type, "resource", 90000, 101, 102, Map.of(), Instant.EPOCH);
        var key = new MetadataApplicationModels.ResourceKey(type, prepared.material().owner(), "resource");
        return new ItemPlan(prepared.reference(), List.of(), MetadataApplicationSupport.head(key, 101L, 7L, nativeHead), action,
                "a".repeat(64), prepared.material().dependenciesDigest(), null, List.of(), null, List.of());
    }
    private static MetadataApplicationModels.RevertItemPlan revert(ItemPlan plan, Object nativeHead, long revision) {
        var after = MetadataApplicationSupport.head(plan.key(), 101L, revision, nativeHead);
        var nativeVersion = new MetadataApplicationModels.NativeVersion(plan.source(), plan.key(), 101L, 102L,
                new NativeMetadataRevision.Counter(revision), plan.semanticDigest(), plan.dependenciesDigest(), null);
        var applied = new MetadataApplicationModels.AppliedItem(plan, nativeVersion, plan.expectedHead(), after);
        return new MetadataApplicationModels.RevertItemPlan(applied, after, plan.expectedHead(), List.of(), false, "a".repeat(64), List.of());
    }
}
