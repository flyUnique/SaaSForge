package io.saasforge.app.reporting.web;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.schedule.CreateReportScheduleCommand;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportScheduleWebMvcTest extends AbstractReportingWebMvcTest {

    @Test
    void scheduleQueryRouteListsAllSchedulesAndAppliesOptionalReportFilter() throws Exception {
        when(scheduleService.list(any(), isNull(), eq(20), eq(0L))).thenReturn(
                new ReportScheduleApplicationService.SchedulePage(List.of(schedule()), 37L));
        when(scheduleService.list(any(), eq(101L), eq(20), eq(0L))).thenReturn(
                new ReportScheduleApplicationService.SchedulePage(List.of(schedule()), 11L));

        mockMvc.perform(get("/api/v1/report-schedules")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("901"))
                .andExpect(jsonPath("$.data.total").value("37"));

        mockMvc.perform(get("/api/v1/report-schedules")
                        .param("reportDefinitionId", "101")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value("11"));

        verify(scheduleService).list(any(), isNull(), eq(20), eq(0L));
        verify(scheduleService).list(any(), eq(101L), eq(20), eq(0L));
    }

    @Test
    void scheduleRoutesUsePathReportScopeAndSerializeLongsAsStrings() throws Exception {
        when(scheduleService.list(any(), eq(101L), eq(20), eq(0L))).thenReturn(
                new ReportScheduleApplicationService.SchedulePage(List.of(schedule()), 37L));
        when(scheduleService.create(any(), any())).thenReturn(schedule());
        when(scheduleService.update(any(), any())).thenReturn(schedule());
        when(scheduleService.enable(any(), eq(101L), eq(901L))).thenReturn(schedule());
        when(scheduleService.disable(any(), eq(101L), eq(901L))).thenReturn(schedule());
        when(scheduleService.trigger(any(), eq(101L), eq(901L))).thenReturn(execution());

        mockMvc.perform(get("/api/v1/reports/101/schedules")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("901"))
                .andExpect(jsonPath("$.data.items[0].reportDefinitionId").value("101"))
                .andExpect(jsonPath("$.data.items[0].reportVersionId").isString())
                .andExpect(jsonPath("$.data.items[0].reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.items[0].selectionMode").value("FIXED"))
                .andExpect(jsonPath("$.data.items[0].routeBindingId").isString())
                .andExpect(jsonPath("$.data.items[0].routeBindingId").value("900"))
                .andExpect(jsonPath("$.data.items[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data.total").value("37"));
        mockMvc.perform(post("/api/v1/reports/101/schedules")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest(true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduledTaskScheduleId").value("801"));
        mockMvc.perform(put("/api/v1/reports/101/schedules/901")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest(false)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/101/schedules/901/enable")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/101/schedules/901/disable")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reports/101/schedules/901/trigger")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("701"))
                .andExpect(jsonPath("$.data.triggerType").value("SCHEDULED"));

        ArgumentCaptor<CreateReportScheduleCommand> command =
                ArgumentCaptor.forClass(CreateReportScheduleCommand.class);
        ArgumentCaptor<SecurityContext> context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(scheduleService).create(context.capture(), command.capture());
        assertThat(context.getValue().tenantId()).isEqualTo(1L);
        assertThat(context.getValue().actor().actorId()).isEqualTo(1001L);
        assertThat(command.getValue().reportDefinitionId()).isEqualTo(101L);
        assertThat(command.getValue().reportVersionId()).isNull();
        assertThat(command.getValue().parameters()).containsEntry("amount", ReportScalar.number("12.50"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenantId", "userId", "principal", "executionPrincipalId"})
    void scheduleApiRejectsTenantUserAndPrincipalOverrides(String fieldName) throws Exception {
        String request = validRequest(true);
        mockMvc.perform(post("/api/v1/reports/101/schedules")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(withUnknownField(request, fieldName)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(scheduleService);
    }

    @Test
    void scheduleRoutesRejectAnonymousCustomerAndApiKeyCallers() throws Exception {
        mockMvc.perform(get("/api/v1/reports/101/schedules"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/reports/101/schedules")
                        .header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        stubApiKey();
        mockMvc.perform(get("/api/v1/reports/101/schedules")
                        .header("X-Api-Key", "test-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(scheduleService);
    }

    private static String validRequest(boolean enabled) {
        return """
                {
                  "reportVersionId": null,
                  "scheduleName": "Daily sales",
                  "cronExpression": "0 0 9 * * *",
                  "timezone": "Asia/Shanghai",
                  "parameters": {"amount": {"type": "NUMBER", "value": 12.50}},
                  "notificationPolicy": {},
                  "sharePolicy": {},
                  "enabled": %s
                }
                """.formatted(enabled);
    }

    private static String withUnknownField(String request, String fieldName) {
        String trimmed = request.trim();
        return trimmed.substring(0, trimmed.length() - 1) + ",\"" + fieldName + "\":\"999\"}";
    }

    private static ReportSchedule schedule() {
        return new ReportSchedule(
                901L, 1L, 1L, 101L, "monthly-sales", 201L, ReportSchedule.SelectionMode.FIXED, 900L, 801L,
                "Daily sales", "Asia/Shanghai", "0 0 9 * * *",
                JsonNodeFactory.instance.objectNode(), 1001L,
                JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(),
                ReportScheduleStatus.ENABLED, 701L, null,
                Instant.parse("2026-08-23T01:00:00Z"), Instant.parse("2026-08-24T01:00:00Z"),
                1001L, 1001L, Instant.parse("2026-08-22T01:00:00Z"),
                Instant.parse("2026-08-23T01:00:00Z"), 3L);
    }

    private static ReportExecution execution() {
        return ReportExecution.queue(
                701L, 1L, 1L, 101L, 201L, 1001L, 1001L, 7001L,
                "schedule:901:6001", ReportTriggerType.SCHEDULED,
                new ReportParameterEnvelope(Map.of()),
                "parameter-digest", "scope-digest", "security-digest", "plan-digest",
                Instant.parse("2026-08-23T01:00:00Z"), 900L);
    }
}
