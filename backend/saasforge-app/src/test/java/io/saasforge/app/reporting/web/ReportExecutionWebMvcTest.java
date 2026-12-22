package io.saasforge.app.reporting.web;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.management.ReportExecutionPage;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportExecutionWebMvcTest extends AbstractReportingWebMvcTest {

    @Test
    void executionListRequiresReadPermissionAndReturnsPagedIdsAsStrings() throws Exception {
        when(managementQueryService.pageExecutions(any(), any())).thenReturn(new ReportExecutionPage(
                java.util.List.of(new ReportExecutionPage.Item(
                        501L, 100L, "monthly-sales", "月度销售报表", 201L, 700L,
                        1001L, "zhangsan", "张三", apiTrigger(),
                        io.saasforge.reporting.domain.execution.ReportExecutionStatus.QUEUED,
                        null, null, NOW, null, null, null, 0L)),
                1L));

        mockMvc.perform(get("/api/v1/report-executions?pageNo=1&pageSize=20")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("501"))
                .andExpect(jsonPath("$.data.items[0].reportCode").value("monthly-sales"))
                .andExpect(jsonPath("$.data.items[0].reportName").value("月度销售报表"))
                .andExpect(jsonPath("$.data.items[0].requesterDisplayName").value("张三"));
    }

    @Test
    void requesterOptionsReturnExecutionScopedUsersForDropdownFilters() throws Exception {
        when(managementQueryService.listExecutionRequesters(any(), eq("zhang"))).thenReturn(java.util.List.of(
                new io.saasforge.reporting.application.management.ReportExecutionRequesterOption(
                        1001L, "zhangsan", "张三")
        ));

        mockMvc.perform(get("/api/v1/report-executions/requesters?keyword=zhang")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].requesterId").value("1001"))
                .andExpect(jsonPath("$.data[0].username").value("zhangsan"))
                .andExpect(jsonPath("$.data[0].displayName").value("张三"));

        verify(managementQueryService).listExecutionRequesters(any(), eq("zhang"));
    }

    @Test
    void submitRequiresIdempotencyHeaderAndSerializesIdsAsStrings() throws Exception {
        when(executionService.submit(any(), any())).thenReturn(execution());

        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "request-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validExecutionRequest()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("300"))
                .andExpect(jsonPath("$.data.reportDefinitionId").value("100"))
                .andExpect(jsonPath("$.data.reportVersionId").value("201"))
                .andExpect(jsonPath("$.data.asyncJobId").value("700"))
                .andExpect(jsonPath("$.data.versionNo").value("0"))
                .andExpect(jsonPath("$.data.parameterEnvelope").doesNotExist())
                .andExpect(jsonPath("$.data.idempotencyKey").doesNotExist())
                .andExpect(jsonPath("$.data.securityDigest").doesNotExist());

        ArgumentCaptor<ReportExecutionApplicationService.SubmitReportCommand> command =
                ArgumentCaptor.forClass(ReportExecutionApplicationService.SubmitReportCommand.class);
        verify(executionService).submit(any(), command.capture());
        assertThat(command.getValue().reportCode()).isEqualTo("monthly-sales");
        assertThat(command.getValue().reportVersionId()).isEqualTo(201L);
        assertThat(command.getValue().idempotencyKey()).isEqualTo("request-123");
        assertThat(command.getValue().triggerType()).isEqualTo(apiTrigger());
        assertThat(command.getValue().parameters()).containsEntry("amount", ReportScalar.number("12.50"));
    }

    @Test
    void executionStatusAndCancelRoutesDelegateCurrentContext() throws Exception {
        when(executionService.get(any(), eq(300L))).thenReturn(execution());
        when(executionService.cancel(any(), eq(300L))).thenReturn(execution());

        mockMvc.perform(get("/api/v1/report-executions/300")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"));
        mockMvc.perform(post("/api/v1/report-executions/300/cancel")
                        .header("Authorization", bearer()))
                .andExpect(status().isOk());

        verify(executionService).get(any(), eq(300L));
        verify(executionService).cancel(any(), eq(300L));
    }

    @Test
    void reportingPathTypeErrorsUseSanitizedInvalidRequest() throws Exception {
        mockMvc.perform(get("/api/v1/report-executions/not-a-number")
                        .header("Authorization", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(executionService);
    }

    @Test
    void submitRejectsMissingOrOversizedIdempotencyKeyBeforeServiceCall() throws Exception {
        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validExecutionRequest()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "x".repeat(129))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validExecutionRequest()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(executionService);
    }

    @Test
    void submitRejectsUntypedFloatingPointAndUnknownFields() throws Exception {
        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "request-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{\"amount\":12.5}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));
        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "request-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"parameters\":{},\"principalId\":\"1001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REPORT_INVALID_REQUEST"));

        verifyNoInteractions(executionService);
    }

    @Test
    void anonymousCustomerAndApiKeyCannotAccessExecutionRoutes() throws Exception {
        mockMvc.perform(get("/api/v1/report-executions/300"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/report-executions/300")
                        .header("Authorization", bearer(customerContext())))
                .andExpect(status().isForbidden());
        stubApiKey();
        mockMvc.perform(get("/api/v1/report-executions/300")
                        .header("X-Api-Key", "test-key"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(executionService);
    }

    @Test
    void reportingLimitErrorsMapToUnprocessableEntity() throws Exception {
        when(executionService.submit(any(), any())).thenThrow(new ReportingRuntimeException(
                ReportingErrorCode.LIMIT_EXCEEDED, "REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED"));

        mockMvc.perform(post("/api/v1/reports/monthly-sales/executions")
                        .header("Authorization", bearer())
                        .header("Idempotency-Key", "request-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validExecutionRequest()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPORT_LIMIT_EXCEEDED"));
    }

    @ParameterizedTest
    @MethodSource("reportingErrorStatuses")
    void reportingErrorsUseStableHttpStatuses(
            ReportingErrorCode errorCode,
            int expectedStatus
    ) throws Exception {
        when(executionService.get(any(), eq(300L))).thenThrow(new ReportingRuntimeException(
                errorCode, errorCode.externalCode()));

        mockMvc.perform(get("/api/v1/report-executions/300")
                        .header("Authorization", bearer()))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(errorCode.externalCode()));
    }

    private static Stream<Arguments> reportingErrorStatuses() {
        return Stream.of(
                Arguments.of(ReportingErrorCode.FORBIDDEN, 403),
                Arguments.of(ReportingErrorCode.NOT_FOUND, 404),
                Arguments.of(ReportingErrorCode.SNAPSHOT_CORRUPT, 500)
        );
    }

    private static String validExecutionRequest() {
        return """
                {
                  "reportVersionId": "201",
                  "parameters": {
                    "amount": {"type": "NUMBER", "value": 12.50}
                  }
                }
                """;
    }

    private static ReportExecution execution() {
        return ReportExecution.queue(
                300L,
                1L,
                1L,
                100L,
                201L,
                1001L,
                1001L,
                700L,
                "request-123",
                apiTrigger(),
                new ReportParameterEnvelope(Map.of()),
                "parameter-digest",
                "data-scope-digest",
                "security-digest",
                "compiled-plan-digest",
                NOW
        , 900L);
    }
}
