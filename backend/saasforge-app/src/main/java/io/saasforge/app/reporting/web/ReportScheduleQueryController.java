package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/report-schedules")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportScheduleQueryController extends ReportingControllerSupport {

    private final ObjectProvider<ReportScheduleApplicationService> scheduleService;

    public ReportScheduleQueryController(
            ObjectProvider<ReportScheduleApplicationService> scheduleService
    ) {
        this.scheduleService = scheduleService;
    }

    @GetMapping
    public WebResponse<PageResult<ReportScheduleView>> list(
            @RequestParam(required = false) Long reportDefinitionId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportScheduleApplicationService.SchedulePage result = required(scheduleService).list(
                context, reportDefinitionId, page.pageSize(), page.offset());
        return WebResponse.success(pageResult(result.items(), result.total(), page, ReportScheduleView::from));
    }
}
