package io.saasforge.app.reporting.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;

import io.saasforge.reporting.application.management.ReportExecutionPage;
import io.saasforge.reporting.application.management.ReportExecutionPageQuery;
import io.saasforge.reporting.application.management.ReportExecutionRequesterOption;
import io.saasforge.reporting.application.management.ReportManagementQueryService;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportExecutionController extends ReportingControllerSupport {

    private final ObjectProvider<ReportExecutionApplicationService> executionService;
    private final ObjectProvider<ReportManagementQueryService> managementQueryService;
    private final ObjectProvider<ReportCanonicalJson> canonicalJsonProvider;

    public ReportExecutionController(
            ObjectProvider<ReportExecutionApplicationService> executionService,
            ObjectProvider<ReportManagementQueryService> managementQueryService,
            ObjectProvider<ReportCanonicalJson> canonicalJson
    ) {
        this.executionService = executionService;
        this.managementQueryService = managementQueryService;
        this.canonicalJsonProvider = canonicalJson;
    }

    @GetMapping("/report-executions")
    public WebResponse<PageResult<ExecutionListItemView>> listExecutions(
            @RequestParam(required = false) Long reportDefinitionId,
            @RequestParam(required = false) ReportExecutionStatus status,
            @RequestParam(required = false) ReportTriggerType triggerType,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) Long requesterId,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest page = page(pageNo, pageSize);
        ReportExecutionPage result = required(managementQueryService).pageExecutions(context(),
                new ReportExecutionPageQuery(reportDefinitionId, status, triggerType, createdFrom, createdTo, requesterId, traceId,
                        (int) page.offset(), page.pageSize()));
        return WebResponse.success(pageResult(result.items(), result.total(), page, ExecutionListItemView::from));
    }

    @GetMapping("/report-executions/requesters")
    public WebResponse<List<ExecutionRequesterOptionView>> listExecutionRequesters(
            @RequestParam(required = false) String keyword
    ) {
        return WebResponse.success(required(managementQueryService)
                .listExecutionRequesters(context(), keyword)
                .stream()
                .map(ExecutionRequesterOptionView::from)
                .toList());
    }

    @PostMapping("/reports/{reportCode}/executions")
    public WebResponse<ReportingWebMapper.ExecutionView> submit(
            @PathVariable String reportCode,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SubmitReportRequest request
    ) {
        SecurityContext context = context();
        ReportExecutionApplicationService.SubmitReportCommand command = request.command(
                reportCode, ReportingStrictRequest.idempotencyKey(idempotencyKey),
                required(canonicalJsonProvider));
        return WebResponse.success(ReportingWebMapper.execution(
                required(executionService).submit(context, command)));
    }

    @GetMapping("/report-executions/{executionId}")
    public WebResponse<ReportingWebMapper.ExecutionView> get(@PathVariable Long executionId) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.execution(
                required(executionService).get(context, executionId)));
    }

    @PostMapping("/report-executions/{executionId}/cancel")
    public WebResponse<ReportingWebMapper.ExecutionView> cancel(@PathVariable Long executionId) {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.execution(
                required(executionService).cancel(context, executionId)));
    }
}

record ExecutionListItemView(String id, String reportDefinitionId, String reportCode, String reportName,
                             String reportVersionId, String asyncJobId, String requestedBy,
                             String requesterUsername, String requesterDisplayName, String triggerType, String status,
                             String errorCode, String errorMessage, java.time.Instant submittedAt,
                             java.time.Instant startedAt, java.time.Instant finishedAt, String snapshotId,
                             String versionNo) {
    static ExecutionListItemView from(ReportExecutionPage.Item value) {
        return new ExecutionListItemView(id(value.id()), id(value.reportDefinitionId()), value.reportCode(),
                value.reportName(), id(value.reportVersionId()), id(value.asyncJobId()), id(value.requestedBy()),
                value.requesterUsername(), value.requesterDisplayName(), value.triggerType().name(),
                value.status().name(), value.errorCode(), value.errorMessage(), value.submittedAt(),
                value.startedAt(), value.finishedAt(), id(value.snapshotId()), id(value.versionNo()));
    }
    private static String id(Long value) { return value == null ? null : value.toString(); }
}

record ExecutionRequesterOptionView(String requesterId, String username, String displayName) {
    static ExecutionRequesterOptionView from(ReportExecutionRequesterOption value) {
        return new ExecutionRequesterOptionView(id(value.requesterId()), value.username(), value.displayName());
    }

    private static String id(Long value) { return value == null ? null : value.toString(); }
}

record SubmitReportRequest(
        Long reportVersionId,
        Map<String, JsonNode> parameters
) implements ReportingStrictRequest {

    ReportExecutionApplicationService.SubmitReportCommand command(
            String reportCode,
            String idempotencyKey,
            ReportCanonicalJson canonicalJson
    ) {
        Map<String, ReportScalar> parsed = ReportingStrictRequest.parameters(parameters, canonicalJson);
        return new ReportExecutionApplicationService.SubmitReportCommand(
                reportCode, reportVersionId, parsed, idempotencyKey, ReportTriggerType.API);
    }
}
