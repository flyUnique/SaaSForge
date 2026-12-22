package io.saasforge.app.retention.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.RetentionHold;
import io.saasforge.retention.application.RetentionHoldPage;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionHoldStatus;
import io.saasforge.retention.application.RetentionRunService;
import io.saasforge.retention.application.RetentionTargetCatalog;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@WebMvcTest(
        controllers = DataRetentionController.class,
        properties = {
                "saasforge.auth.token-secret=data-retention-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class DataRetentionWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private RetentionTargetCatalog targetCatalog;

    @MockitoBean
    private RetentionRunService runService;

    @MockitoBean
    private RetentionHoldService holdService;

    @Test
    void runEndpointAcceptsOnlyServerScopedRequestAndReturnsStringJobId() throws Exception {
        when(runService.submit(any(SecurityContext.class), any())).thenReturn(991L);

        mockMvc.perform(post("/api/v1/data-retention/runs")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dryRun":true,"targetCodes":["messaging-outbox"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value("991"));

        verify(runService).submit(
                argThat(context -> context.tenantId().equals(1L)),
                argThat(request -> request.dryRun()
                        && request.targetCodes().equals(Set.of("messaging-outbox")))
        );

        mockMvc.perform(post("/api/v1/data-retention/runs")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dryRun":false,"tenantId":2}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsNonPlatformTenantAndApiKey() throws Exception {
        when(runService.submit(argThat(context -> context.tenantId().equals(2L)), any()))
                .thenThrow(DataRetentionException.platformOnly());

        mockMvc.perform(post("/api/v1/data-retention/runs")
                        .header("Authorization", bearer(nonPlatformContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("DATA_RETENTION_PLATFORM_ONLY"));

        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(apiKeyContext());
        mockMvc.perform(get("/api/v1/data-retention/targets")
                        .header("X-Api-Key", "retention-key"))
                .andExpect(status().isForbidden());
    }

    @Test
    void pagesTargetsAndUsesReadPermission() throws Exception {
        when(targetCatalog.listTargets(any(SecurityContext.class))).thenReturn(List.of(
                new io.saasforge.retention.core.RetentionTargetView("messaging-outbox",
                        io.saasforge.retention.core.RetentionResourceScope.APP, List.of(new RetentionPolicyView(
                        "messaging-outbox",
                        10,
                        RetentionAction.DELETE,
                        Duration.ofDays(30),
                        Duration.ofDays(30),
                        false
                )))
        ));

        mockMvc.perform(get("/api/v1/data-retention/targets")
                        .header("Authorization", bearer())
                        .param("pageNo", "1")
                        .param("pageSize", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].targetCode").value("messaging-outbox"))
                .andExpect(jsonPath("$.data.items[0].stages[0].defaultAge").value("P30D"))
                .andExpect(jsonPath("$.data.total").value("1"));

        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("maintenance:data-retention:read")
                        && request.resourceCode().equals("maintenance:data-retention")
                        && request.requiredScope() == DataScopeType.ALL
        ));
    }

    @Test
    void createsListsAndIdempotentlyReleasesHoldsWithStringIds() throws Exception {
        RetentionHold active = hold(RetentionHoldStatus.ACTIVE, null, null);
        RetentionHold released = hold(
                RetentionHoldStatus.RELEASED,
                1001L,
                Instant.parse("2026-08-09T09:30:00Z")
        );
        when(holdService.create(any(SecurityContext.class), any())).thenReturn(active);
        when(holdService.page(any(SecurityContext.class), any()))
                .thenReturn(new RetentionHoldPage(List.of(active), 1, 1, 20));
        when(holdService.release(any(SecurityContext.class), any(Long.class))).thenReturn(released);

        mockMvc.perform(post("/api/v1/data-retention/holds")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId":"7",
                                  "targetCode":"messaging-outbox",
                                  "resourceId":"88",
                                  "reason":"regulatory investigation",
                                  "holdUntil":"2026-12-31T00:00:00Z"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("7001"))
                .andExpect(jsonPath("$.data.tenantId").value("7"))
                .andExpect(jsonPath("$.data.resourceId").value("88"));

        mockMvc.perform(get("/api/v1/data-retention/holds")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("7001"));

        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(post("/api/v1/data-retention/holds/7001/release")
                            .header("Authorization", bearer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("RELEASED"))
                    .andExpect(jsonPath("$.data.releasedBy").value("1001"));
        }
    }

    @Test
    void boundsHoldPageSizeBeforeCallingService() throws Exception {
        mockMvc.perform(get("/api/v1/data-retention/holds")
                        .header("Authorization", bearer())
                        .param("pageSize", "101"))
                .andExpect(status().isBadRequest());

        verify(holdService, never()).page(any(), any());
    }

    private static RetentionHold hold(
            RetentionHoldStatus status,
            Long releasedBy,
            Instant releasedAt
    ) {
        return new RetentionHold(
                7001L,
                1L,
                7L,
                "messaging-outbox",
                88L,
                "regulatory investigation",
                status,
                Instant.parse("2026-12-31T00:00:00Z"),
                1001L,
                Instant.parse("2026-08-09T09:00:00Z"),
                releasedBy,
                releasedAt,
                status == RetentionHoldStatus.RELEASED ? 1L : 0L
        );
    }

    private static SecurityContext nonPlatformContext() {
        return new SecurityContext(
                new TenantContext(2L, "tenant-2", "CUSTOMER", "Tenant 2", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(),
                List.of(new SecurityDataScope("maintenance:data-retention", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-non-platform",
                AuthenticationMethod.BEARER
        );
    }
}
