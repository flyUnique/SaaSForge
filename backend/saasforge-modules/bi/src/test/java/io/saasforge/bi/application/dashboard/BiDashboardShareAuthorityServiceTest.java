package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiQueryShareAuthority;
import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiDashboardShareAuthorityServiceTest {
    private final PublishedDashboardQueryService dashboards = mock(PublishedDashboardQueryService.class);
    private final BiChartRepository charts = mock(BiChartRepository.class);
    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final BiShareQueryAuthorityPort queries = mock(BiShareQueryAuthorityPort.class);
    private final BiShareIssuerContextPort issuers = mock(BiShareIssuerContextPort.class);
    private final SecurityContext issuer = BiDashboardRuntimeFixtures.viewer("bi:dashboard:view", "orders:record:read");
    private final BiDashboardShareAuthorityService service = new BiDashboardShareAuthorityService(dashboards, charts,
            datasets, queries, issuers, Clock.fixed(BiDashboardRuntimeFixtures.NOW, ZoneOffset.UTC));

    @Test
    void snapshotsEveryPinnedQueryAndExecutesAsGrantWithoutIssuerRolesOrIdentity() {
        stub(DataScopeType.DEPARTMENT);
        var prepared = service.prepare(issuer, "TEST_DASHBOARD", 3);
        var grant = service.authorize(reference(prepared.payload()));
        assertThat(grant.actor().actorType()).isEqualTo(PrincipalType.GRANT);
        assertThat(grant.actor().actorId()).isEqualTo(71L).isNotEqualTo(issuer.actor().actorId());
        assertThat(grant.authMethod()).isEqualTo(AuthenticationMethod.SHARE_LINK);
        assertThat(grant.roleCodes()).isEmpty();
        assertThat(grant.permissionCodes()).containsExactlyInAnyOrder("bi:dashboard:view", "orders:record:read");
        assertThat(grant.dataScopes()).containsExactly(new SecurityDataScope("orders", DataScopeType.DEPARTMENT, null));
        assertThat(grant.orgIds()).containsExactly(9L);
        assertThat(prepared.queries()).hasSize(1);
    }

    @Test
    void rejectsLegacyMalformedCrossScopeAndExpiredSnapshotsWithoutDefaultingAuthority() {
        stub(DataScopeType.ALL);
        var prepared = service.prepare(issuer, "TEST_DASHBOARD", 3);
        assertThatThrownBy(() -> service.authorize(reference(Map.of()))).hasMessageContaining("分享已失效");
        var malformed = new java.util.LinkedHashMap<>(prepared.payload());
        malformed.put("queries", List.of(Map.of("scopeType", "ALL")));
        assertThatThrownBy(() -> service.authorize(reference(malformed))).hasMessageContaining("分享已失效");
        var other = new java.util.LinkedHashMap<>(prepared.payload());
        other.put("appId", "2");
        assertThatThrownBy(() -> service.authorize(reference(other))).hasMessageContaining("分享已失效");
        var ref = reference(prepared.payload());
        assertThatThrownBy(() -> service.authorize(new BiDashboardShareAuthorityService.ShareReference(
                ref.shareId(), ref.appId(), ref.appCode(), ref.tenantId(), ref.issuerId(), ref.dashboardCode(),
                ref.dashboardVersionId(), ref.revisionNo(), BiDashboardRuntimeFixtures.NOW, ref.payload())))
                .hasMessageContaining("分享已失效");
    }

    @Test
    void issuerRevocationScopeChangesAndNewPublicationInvalidatePriorAuthority() {
        stub(DataScopeType.ALL);
        var prepared = service.prepare(issuer, "TEST_DASHBOARD", 3);
        when(issuers.reload(any(), any(), any(), any())).thenThrow(new IllegalStateException("member revoked"));
        assertThatThrownBy(() -> service.authorize(reference(prepared.payload()))).hasMessageContaining("分享已失效");
        org.mockito.Mockito.doReturn(issuer).when(issuers).reload(any(), any(), any(), any());
        when(queries.capture(any(), eq(1200L))).thenReturn(authority(DataScopeType.DEPARTMENT));
        assertThatThrownBy(() -> service.authorize(reference(prepared.payload()))).hasMessageContaining("分享已失效");
        when(queries.capture(any(), eq(1200L))).thenReturn(authority(DataScopeType.ALL));
        when(dashboards.getPublished(any(), eq("TEST_DASHBOARD"))).thenThrow(
                new IllegalStateException("dashboard disabled or revision replaced"));
        assertThatThrownBy(() -> service.authorize(reference(prepared.payload()))).hasMessageContaining("分享已失效");
    }

    private void stub(DataScopeType type) {
        var version = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)), List.of());
        var definition = BiDashboardDefinitionView.of(BiDashboardRuntimeFixtures.dashboard(version.versionId()), version, Map.of());
        when(dashboards.getPublished(any(), eq("TEST_DASHBOARD"))).thenReturn(definition);
        when(charts.findPinnedAggregate(1L, 500L)).thenReturn(Optional.of(BiDashboardRuntimeFixtures.chartVersion(50L, 500L, 200L)));
        when(datasets.findPinnedAggregate(1L, 200L)).thenReturn(Optional.of(BiDashboardRuntimeFixtures.datasetVersion(20L, 200L)));
        when(queries.capture(any(), eq(1200L))).thenReturn(authority(type));
        when(issuers.reload(1L, "platform", 9L, 701L)).thenReturn(issuer);
    }

    private BiQueryShareAuthority authority(DataScopeType type) {
        return new BiQueryShareAuthority(1200L, BiDashboardRuntimeFixtures.QUERY_DIGEST,
                BiDashboardRuntimeFixtures.SCOPE_DIGEST, (type == DataScopeType.ALL ? "a" : "b").repeat(64),
                List.of(new SecurityDataScope("orders", type, null)), Set.of("orders:record:read"), Set.of(9L), Set.of());
    }

    private BiDashboardShareAuthorityService.ShareReference reference(Map<String, Object> payload) {
        return new BiDashboardShareAuthorityService.ShareReference(71L, 1L, "platform", 9L, 701L,
                "TEST_DASHBOARD", 100L, 3, BiDashboardRuntimeFixtures.NOW.plusSeconds(600), payload);
    }
}
