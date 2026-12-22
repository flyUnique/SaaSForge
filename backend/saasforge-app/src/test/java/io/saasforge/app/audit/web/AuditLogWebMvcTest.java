package io.saasforge.app.audit.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.audit.application.AuditLogPage;
import io.saasforge.audit.application.AuditLogQuery;
import io.saasforge.audit.application.AuditLogQueryService;
import io.saasforge.audit.application.AuditLogView;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.iam.application.AuthenticateApiKeyCommand;
import io.saasforge.security.DataScopeType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AuditLogController.class,
        properties = {
                "saasforge.auth.token-secret=audit-log-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class AuditLogWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private AuditLogQueryService queryService;

    @Test
    void listsAuditLogsUsingTheCurrentSecurityContext() throws Exception {
        when(queryService.list(any())).thenReturn(new AuditLogPage(List.of(view()), 26, 2, 25));

        mockMvc.perform(get("/api/v1/audit/logs")
                        .header("Authorization", bearer())
                        .param("action", "file.asset.downloaded")
                        .param("resourceType", "file.asset")
                        .param("resourceId", "asset-001")
                        .param("traceId", "trace-001")
                        .param("occurredFrom", "2026-07-20T08:00:00Z")
                        .param("occurredTo", "2026-07-20T09:00:00Z")
                        .param("pageNo", "2")
                        .param("pageSize", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].eventId").value("event-001"))
                .andExpect(jsonPath("$.data.items[0].payload").value("{\"fileRef\":\"file-001\"}"))
                .andExpect(jsonPath("$.data.total").value("26"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(25));

        ArgumentCaptor<AuditLogQuery> captor = ArgumentCaptor.forClass(AuditLogQuery.class);
        verify(queryService).list(captor.capture());
        assertThat(captor.getValue().context().appId()).isEqualTo(1L);
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().action()).isEqualTo("file.asset.downloaded");
        assertThat(captor.getValue().pageNo()).isEqualTo(2);
        assertThat(captor.getValue().pageSize()).isEqualTo(25);
        verify(authorizationPort).authorize(any(), argThat(request ->
                request.permissionCode().equals("audit:operation-log:read")
                        && request.resourceCode().equals("audit:operation-log")
                        && request.requiredScope() == DataScopeType.ALL
        ));
    }

    @Test
    void rejectsApiKeyAuthentication() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any(AuthenticateApiKeyCommand.class)))
                .thenReturn(apiKeyContext());

        mockMvc.perform(get("/api/v1/audit/logs")
                        .header("X-Api-Key", "audit-log-key"))
                .andExpect(status().isForbidden());
    }

    private static AuditLogView view() {
        return new AuditLogView(
                "event-001",
                "audit.recorded",
                1,
                "SYS_USER",
                1001L,
                "Ada",
                "file.asset.downloaded",
                "file.asset",
                "asset-001",
                "ASSET-001",
                AuditOutcome.SUCCESS,
                null,
                Instant.parse("2026-07-20T08:30:00Z"),
                "trace-001",
                AuditPayloadSensitivity.SENSITIVE_MASKED,
                AuditPayloadPersistencePolicy.MASKED,
                "{\"fileRef\":\"file-001\"}",
                Instant.parse("2026-07-20T08:30:01Z")
        );
    }
}
