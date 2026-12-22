package io.saasforge.app.bi.web;

import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.security.SecurityContext;
import io.saasforge.sharelink.application.CreateResourceShareLinkCommand;
import io.saasforge.sharelink.application.CreatedResourceShareLink;
import io.saasforge.sharelink.application.ResolvedResourceShareLink;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BiDashboardShareWebMvcTest extends AbstractBiWebMvcTest {

    private static final Instant EXPIRES_AT = Instant.parse("2026-08-27T10:00:00Z");
    private BiDashboardShareAuthorityService actualAuthority;

    @BeforeEach
    void shareAuthority() {
        BiShareIssuerContextPort issuers = (app, code, tenant, issuer) -> adminContext(Set.of("bi:dashboard:view"));
        actualAuthority = new BiDashboardShareAuthorityService(publishedDashboardQueryService,
                mock(BiChartRepository.class), mock(BiDatasetRepository.class), mock(BiShareQueryAuthorityPort.class),
                issuers, Clock.fixed(Instant.parse("2026-08-20T10:00:00Z"), ZoneOffset.UTC));
        when(publishedDashboardQueryService.getPublished(any(), anyString())).thenReturn(definition(209001L, 2));
        when(shareAuthority.prepare(any(), anyString(), anyInt())).thenAnswer(invocation -> actualAuthority.prepare(
                invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2)));
        when(shareAuthority.authorize(any())).thenAnswer(invocation -> actualAuthority.authorize(invocation.getArgument(0)));
    }

    @Test
    void createsGenericShareLinkForPinnedPublishedDashboardRevision() throws Exception {
        when(publishedDashboardQueryService.getPublished(any(), eq("DASH_DAILY_REPORT")))
                .thenReturn(definition(209001L, 2));
        when(resourceShareLinkService.create(any(), any()))
                .thenReturn(new CreatedResourceShareLink(
                        71L,
                        "share-token-abc",
                        "BI_DASHBOARD_VIEW",
                        "BI_DASHBOARD",
                        "DASH_DAILY_REPORT",
                        209001L,
                        2,
                        EXPIRES_AT
                ));

        mockMvc.perform(post("/api/v1/bi/dashboards/DASH_DAILY_REPORT/share-links")
                        .header("Authorization", adminBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shareLinkId").value("71"))
                .andExpect(jsonPath("$.data.shareToken").value("share-token-abc"))
                .andExpect(jsonPath("$.data.scenario").value("BI_DASHBOARD_VIEW"))
                .andExpect(jsonPath("$.data.resourceType").value("BI_DASHBOARD"))
                .andExpect(jsonPath("$.data.resourceCode").value("DASH_DAILY_REPORT"))
                .andExpect(jsonPath("$.data.resourceVersionId").value("209001"))
                .andExpect(jsonPath("$.data.resourceRevision").value(2))
                .andExpect(jsonPath("$.data.expiresAt").value("2026-08-27 18:00:00"));

        ArgumentCaptor<CreateResourceShareLinkCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateResourceShareLinkCommand.class);
        verify(resourceShareLinkService).create(any(), commandCaptor.capture());
        assertThat(commandCaptor.getValue().scenario()).isEqualTo("BI_DASHBOARD_VIEW");
        assertThat(commandCaptor.getValue().resourceType()).isEqualTo("BI_DASHBOARD");
        assertThat(commandCaptor.getValue().resourceCode()).isEqualTo("DASH_DAILY_REPORT");
        assertThat(commandCaptor.getValue().resourceVersionId()).isEqualTo(209001L);
        assertThat(commandCaptor.getValue().resourceRevision()).isEqualTo(2);
        assertThat(commandCaptor.getValue().extensionPayload()).containsEntry("schemaVersion", 1);
    }

    @Test
    void shareCreationRequiresExactCurrentRevisionBeforeTokenIsCreated() throws Exception {
        when(publishedDashboardQueryService.getPublished(any(), eq("DASH_DAILY_REPORT")))
                .thenReturn(definition(209001L, 3));

        mockMvc.perform(post("/api/v1/bi/dashboards/DASH_DAILY_REPORT/share-links")
                        .header("Authorization", adminBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BI_DASHBOARD_REVISION_CHANGED"));

        verify(resourceShareLinkService, never()).create(any(), any());
    }

    @Test
    void publicShareDefinitionDoesNotRequireLoginAndUsesPinnedShareContext() throws Exception {
        when(resourceShareLinkService.resolve(
                        "share-token-abc",
                        "BI_DASHBOARD_VIEW",
                        "BI_DASHBOARD"))
                .thenAnswer(invocation -> resolvedShare(209001L, 2));
        when(publishedDashboardQueryService.getShared(
                        any(), eq("DASH_DAILY_REPORT"), eq(209001L), eq(2)))
                .thenReturn(definition(209001L, 2));

        mockMvc.perform(get("/api/v1/public/share-links/share-token-abc/bi-dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dashboardCode").value("DASH_DAILY_REPORT"))
                .andExpect(jsonPath("$.data.dashboardVersionId").value("209001"))
                .andExpect(jsonPath("$.data.revisionNo").value(2));

        ArgumentCaptor<SecurityContext> contextCaptor =
                ArgumentCaptor.forClass(SecurityContext.class);
        verify(publishedDashboardQueryService).getShared(
                contextCaptor.capture(), eq("DASH_DAILY_REPORT"), eq(209001L), eq(2));
        assertThat(contextCaptor.getValue().tenantId()).isEqualTo(1L);
        assertThat(contextCaptor.getValue().appId()).isEqualTo(1L);
    }

    @Test
    void publicShareQueryDoesNotRequireLoginAndPinsExpectedRevisionFromToken() throws Exception {
        when(resourceShareLinkService.resolve(
                        "share-token-abc",
                        "BI_DASHBOARD_VIEW",
                        "BI_DASHBOARD"))
                .thenAnswer(invocation -> resolvedShare(209001L, 2));
        when(publishedDashboardQueryService.queryShared(any(), any(), eq(209001L), eq(2)))
                .thenReturn(new BiDashboardQueryResult(
                        209001L,
                        2,
                        List.of(),
                        Instant.parse("2026-08-20T10:00:00Z"),
                        Instant.parse("2026-08-20T10:00:01Z"),
                        "trace-share"
                ));

        mockMvc.perform(post("/api/v1/public/share-links/share-token-abc/bi-dashboard/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"forceRefresh\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dashboardVersionId").value("209001"))
                .andExpect(jsonPath("$.data.revisionNo").value(2));

        ArgumentCaptor<BiDashboardQueryCommand> commandCaptor =
                ArgumentCaptor.forClass(BiDashboardQueryCommand.class);
        verify(publishedDashboardQueryService).queryShared(
                any(), commandCaptor.capture(), eq(209001L), eq(2));
        assertThat(commandCaptor.getValue().dashboardCode()).isEqualTo("DASH_DAILY_REPORT");
        assertThat(commandCaptor.getValue().expectedRevision()).isEqualTo(2);
    }

    @Test
    void authenticatedDashboardEndpointsStillRejectAnonymousUsers() throws Exception {
        mockMvc.perform(get("/api/v1/bi/dashboards/DASH_DAILY_REPORT/published"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(resourceShareLinkService);
    }

    @Test
    void unsupportedOrOversizedAuthorityNeverCreatesAToken() throws Exception {
        org.mockito.Mockito.doReturn(
                new BiDashboardShareAuthorityService.Prepared(definition(209001L, 2),
                        Map.of("schemaVersion", 1, "oversized", "x".repeat(8192)), List.of()))
                .when(shareAuthority).prepare(any(), anyString(), anyInt());
        mockMvc.perform(post("/api/v1/bi/dashboards/DASH_DAILY_REPORT/share-links")
                        .header("Authorization", adminBearer("bi:dashboard:view"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedRevision\":2}"))
                .andExpect(status().isBadRequest());
        verify(resourceShareLinkService, never()).create(any(), any());
    }

    @Test
    void legacyShareWithoutAnAuthoritySnapshotIsUnavailableBeforeQuery() throws Exception {
        var original = resolvedShare(209001L, 2);
        when(resourceShareLinkService.resolve("legacy-token", "BI_DASHBOARD_VIEW", "BI_DASHBOARD"))
                .thenReturn(new ResolvedResourceShareLink(original.shareLinkId(), original.appId(), original.appCode(),
                        original.appName(), original.tenantId(), original.tenantCode(), original.tenantType(), original.tenantName(),
                        original.scenario(), original.resourceType(), original.resourceCode(), original.resourceVersionId(),
                        original.resourceRevision(), original.expiresAt(), original.createdBy()));
        mockMvc.perform(post("/api/v1/public/share-links/legacy-token/bi-dashboard/query")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"forceRefresh\":false}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BI_SHARE_UNAVAILABLE"));
        verify(publishedDashboardQueryService, never()).queryShared(any(), any(), any(), anyInt());
    }

    private static BiDashboardDefinitionView definition(Long versionId, int revisionNo) {
        return new BiDashboardDefinitionView(
                31L,
                "DASH_DAILY_REPORT",
                "日报经营看板",
                versionId,
                revisionNo,
                "日报经营看板",
                true,
                1,
                12,
                24,
                8,
                List.of(),
                List.of(),
                List.of(),
                Map.of()
        );
    }

    private ResolvedResourceShareLink resolvedShare(Long versionId, int revisionNo) {
        return new ResolvedResourceShareLink(
                71L,
                1L,
                "app-one",
                "Platform Console",
                1L,
                "admin",
                "ADMIN",
                "Admin Tenant",
                "BI_DASHBOARD_VIEW",
                "BI_DASHBOARD",
                "DASH_DAILY_REPORT",
                versionId,
                revisionNo,
                EXPIRES_AT,
                1001L,
                actualAuthority.prepare(adminContext(Set.of("bi:dashboard:view")), "DASH_DAILY_REPORT", revisionNo).payload()
        );
    }
}
