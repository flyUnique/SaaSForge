package io.saasforge.app.reporting.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.operations.InvalidateReportPlanCacheCommand;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/reports/operations")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportOperationsController extends ReportingControllerSupport {

    private final ObjectProvider<ReportOperationsQueryService> operationsService;

    public ReportOperationsController(
            ObjectProvider<ReportOperationsQueryService> operationsService
    ) {
        this.operationsService = operationsService;
    }

    @GetMapping("/overview")
    public WebResponse<ReportingWebMapper.OperationsOverviewView> overview() {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.operationsOverview(
                required(operationsService).overview(context)));
    }

    @GetMapping("/quotas")
    public WebResponse<List<ReportingWebMapper.OperationsQuotaView>> quotas() {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.operationsQuotas(
                required(operationsService).quotas(context)));
    }

    @GetMapping("/trends")
    public WebResponse<ReportingWebMapper.OperationsTrendsView> trends() {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.operationsTrends(
                required(operationsService).trends(context)));
    }

    @PostMapping("/cache/invalidate")
    public WebResponse<ReportingWebMapper.OperationsCacheView> invalidateCache(
            @RequestBody(required = false) InvalidateReportPlanCacheRequest request
    ) {
        SecurityContext context = context();
        InvalidateReportPlanCacheCommand command = request == null
                ? new InvalidateReportPlanCacheCommand(null)
                : request.command();
        return WebResponse.success(ReportingWebMapper.operationsCache(
                required(operationsService).invalidateCache(context, command)));
    }
}

record InvalidateReportPlanCacheRequest(Long reportVersionId) implements ReportingStrictRequest {

    InvalidateReportPlanCacheCommand command() {
        return new InvalidateReportPlanCacheCommand(reportVersionId);
    }
}
