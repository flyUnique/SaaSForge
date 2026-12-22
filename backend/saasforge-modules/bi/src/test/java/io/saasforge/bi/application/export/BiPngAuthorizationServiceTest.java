package io.saasforge.bi.application.export;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiPngAuthorizationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-13T08:10:00Z");
    private static final Duration VALIDITY = Duration.ofHours(1);

    private final PublishedDashboardQueryService dashboardQueryService =
            mock(PublishedDashboardQueryService.class);
    private final BiPngAuthorizationService service = new BiPngAuthorizationService(
            dashboardQueryService, Clock.fixed(NOW, ZoneOffset.UTC),
            () -> "png-auth-1", VALIDITY);

    @Test
    void authorizesPngExportWithRevisionCheck() {
        SecurityContext context = viewer(
                "bi:dashboard:view", "bi:dashboard:extra", "bi:dashboard:export");
        when(dashboardQueryService.getPublished(context, "TEST_DASHBOARD"))
                .thenReturn(definition(3));

        BiPngAuthorizationService.Authorization authorization =
                service.authorize(context, "TEST_DASHBOARD", 3);

        assertThat(authorization.authorizationId()).isEqualTo("png-auth-1");
        assertThat(authorization.expiresAt()).isEqualTo(NOW.plus(VALIDITY));
    }

    @Test
    void pngAuthorizationRequiresExportPermissionBeforePublishedLookup() {
        SecurityContext context = viewer("bi:dashboard:view", "bi:dashboard:extra");

        assertThatThrownBy(() -> service.authorize(context, "TEST_DASHBOARD", 3))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_PERMISSION_DENIED");

        verify(dashboardQueryService, never()).getPublished(context, "TEST_DASHBOARD");
    }

    @Test
    void pngAuthorizationRejectsRevisionDrift() {
        SecurityContext context = viewer(
                "bi:dashboard:view", "bi:dashboard:extra", "bi:dashboard:export");
        when(dashboardQueryService.getPublished(context, "TEST_DASHBOARD"))
                .thenReturn(definition(4));

        assertThatThrownBy(() -> service.authorize(context, "TEST_DASHBOARD", 3))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DASHBOARD_REVISION_CHANGED");

    }

    private static BiDashboardDefinitionView definition(int revisionNo) {
        return new BiDashboardDefinitionView(
                10L, "TEST_DASHBOARD", "Test Dashboard", 100L, revisionNo,
                "Runtime Dashboard", true, 1, 12, 80, 16,
                List.of(), List.of(), List.of(), Map.of());
    }

    private static SecurityContext viewer(String... permissions) {
        return new SecurityContext(
                new TenantContext(9L, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "Viewer", "INTERNAL"),
                Set.of("BI_VIEWER"),
                Set.of(permissions),
                List.of(),
                "trace-bi");
    }
}
