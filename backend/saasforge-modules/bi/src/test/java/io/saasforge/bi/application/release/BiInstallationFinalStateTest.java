package io.saasforge.bi.application.release;

import io.saasforge.bi.application.common.BiDependencySelection;

import io.saasforge.bi.application.dashboard.BiDashboardDependencies;
import io.saasforge.bi.application.dashboard.BiDashboardValidator;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiInstallationFinalStateTest {
    @Test
    void pinnedReplayCannotBypassMissingExactWidgetDependencies() {
        Instant now = Instant.parse("2026-10-03T10:00:00Z");
        var catalog = mock(BiPermissionCatalogPort.class);
        when(catalog.isEnabled(any(), any())).thenReturn(true);
        var parent = BiDashboard.create(31L, 2L, "OVERVIEW", "概览", "完整依赖", 7L, now);
        var version = BiDashboardVersion.draft(32L, 2L, 31L, 1, "概览", null, null, null,
                DashboardLayout.standard(), List.of(new BiDashboardWidget("overview", 41L, 0, 0, 12, 4, 4, 2, null, true, null)),
                List.of(), List.of(), 7L, now);
        var validator = new BiDashboardValidator(catalog, new io.saasforge.bi.application.dashboard.RegisteredBiDashboardRenderers(List.of()), Clock.fixed(now, ZoneOffset.UTC));
        var unverifiedHistory = new BiDashboardDependencies(List.of(), 1);
        assertThat(validator.validate(parent, version, unverifiedHistory, BiDependencySelection.PINNED).issues())
                .extracting("code").contains("BI_DASHBOARD_DEPENDENCY_CHANGED");
    }
}
