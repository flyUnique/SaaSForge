package io.saasforge.app.reporting.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.schedule.CreateReportScheduleCommand;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.reporting.application.schedule.UpdateReportScheduleCommand;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/reports/{reportId}/schedules")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportScheduleController extends ReportingControllerSupport {

    private final ObjectProvider<ReportScheduleApplicationService> scheduleService;
    private final ObjectProvider<ReportCanonicalJson> canonicalJsonProvider;

    public ReportScheduleController(
            ObjectProvider<ReportScheduleApplicationService> scheduleService,
            ObjectProvider<ReportCanonicalJson> canonicalJson
    ) {
        this.scheduleService = scheduleService;
        this.canonicalJsonProvider = canonicalJson;
    }

    @GetMapping
    public WebResponse<PageResult<ReportScheduleView>> list(
            @PathVariable Long reportId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportScheduleApplicationService.SchedulePage result = required(scheduleService).list(
                context, reportId, page.pageSize(), page.offset());
        return WebResponse.success(pageResult(result.items(), result.total(), page, ReportScheduleView::from));
    }

    @GetMapping("/{scheduleId}")
    public WebResponse<ReportScheduleView> get(@PathVariable Long reportId, @PathVariable Long scheduleId) {
        return WebResponse.success(ReportScheduleView.from(
                required(scheduleService).get(context(), reportId, scheduleId)));
    }

    @PostMapping
    public WebResponse<ReportScheduleView> create(
            @PathVariable Long reportId,
            @RequestBody ReportScheduleRequest request
    ) {
        return WebResponse.success(ReportScheduleView.from(required(scheduleService).create(
                context(), request.createCommand(reportId, canonicalJson()))));
    }

    @PutMapping("/{scheduleId}")
    public WebResponse<ReportScheduleView> update(
            @PathVariable Long reportId,
            @PathVariable Long scheduleId,
            @RequestBody ReportScheduleRequest request
    ) {
        return WebResponse.success(ReportScheduleView.from(required(scheduleService).update(
                context(), request.updateCommand(reportId, scheduleId, canonicalJson()))));
    }

    @PostMapping("/{scheduleId}/enable")
    public WebResponse<ReportScheduleView> enable(@PathVariable Long reportId, @PathVariable Long scheduleId) {
        return WebResponse.success(ReportScheduleView.from(
                required(scheduleService).enable(context(), reportId, scheduleId)));
    }

    @PostMapping("/{scheduleId}/disable")
    public WebResponse<ReportScheduleView> disable(@PathVariable Long reportId, @PathVariable Long scheduleId) {
        return WebResponse.success(ReportScheduleView.from(
                required(scheduleService).disable(context(), reportId, scheduleId)));
    }

    @PostMapping("/{scheduleId}/trigger")
    public WebResponse<ReportingWebMapper.ExecutionView> trigger(
            @PathVariable Long reportId,
            @PathVariable Long scheduleId
    ) {
        return WebResponse.success(ReportingWebMapper.execution(
                required(scheduleService).trigger(context(), reportId, scheduleId)));
    }

    private ReportCanonicalJson canonicalJson() {
        return required(canonicalJsonProvider);
    }
}

record ReportScheduleRequest(
        Long reportVersionId,
        String scheduleName,
        String cronExpression,
        String timezone,
        Map<String, JsonNode> parameters,
        JsonNode notificationPolicy,
        JsonNode sharePolicy,
        boolean enabled,
        ReportSchedule.SelectionMode selectionMode
) implements ReportingStrictRequest {

    CreateReportScheduleCommand createCommand(Long reportId, ReportCanonicalJson canonicalJson) {
        validate();
        return new CreateReportScheduleCommand(
                ReportingStrictRequest.requiredId(reportId), parsedReportVersionId(), scheduleName, cronExpression,
                timezone, ReportingStrictRequest.parameters(parameters, canonicalJson), object(notificationPolicy),
                object(sharePolicy), enabled, mode());
    }

    UpdateReportScheduleCommand updateCommand(Long reportId, Long scheduleId, ReportCanonicalJson canonicalJson) {
        validate();
        return new UpdateReportScheduleCommand(
                ReportingStrictRequest.requiredId(reportId), ReportingStrictRequest.requiredId(scheduleId),
                parsedReportVersionId(), scheduleName, cronExpression, timezone,
                ReportingStrictRequest.parameters(parameters, canonicalJson), object(notificationPolicy),
                object(sharePolicy), enabled, mode());
    }

    private Long parsedReportVersionId() {
        return reportVersionId == null ? null : ReportingStrictRequest.requiredId(reportVersionId);
    }

    private ReportSchedule.SelectionMode mode() {
        return selectionMode == null ? ReportSchedule.SelectionMode.FIXED : selectionMode;
    }

    @Override
    @JsonAnySetter
    public void rejectUnknownField(String fieldName, Object value) {
        ReportingStrictRequest.super.rejectUnknownField(fieldName, value);
    }

    private void validate() {
        if (scheduleName == null || scheduleName.isBlank()
                || cronExpression == null || cronExpression.isBlank()
                || timezone == null || timezone.isBlank()) {
            throw ReportingStrictRequest.invalidRequest();
        }
    }

    private static JsonNode object(JsonNode value) {
        if (value == null) {
            return JsonNodeFactory.instance.objectNode();
        }
        if (!value.isObject()) {
            throw ReportingStrictRequest.invalidRequest();
        }
        return value;
    }
}

record ReportScheduleView(
        String id,
        String reportDefinitionId,
        String reportCode,
        String reportVersionId,
        String selectionMode,
        String routeBindingId,
        String scheduledTaskScheduleId,
        String scheduleName,
        String timezone,
        String cronExpression,
        JsonNode parameters,
        JsonNode notificationPolicy,
        JsonNode sharePolicy,
        String status,
        String lastExecutionId,
        String lastSnapshotId,
        Instant lastTriggerAt,
        Instant nextTriggerAt,
        Instant createdAt,
        Instant updatedAt,
        String versionNo
) {
    static ReportScheduleView from(ReportSchedule value) {
        return new ReportScheduleView(
                id(value.id()), id(value.reportDefinitionId()), value.reportCode(), id(value.reportVersionId()),
                value.selectionMode().name(), id(value.routeBindingId()),
                id(value.scheduledTaskScheduleId()), value.scheduleName(), value.timezone(), value.cronExpression(),
                value.parameters(), value.notificationPolicy(), value.sharePolicy(), value.status().name(),
                id(value.lastExecutionId()), id(value.lastSnapshotId()), value.lastTriggerAt(),
                value.nextTriggerAt(), value.createdAt(), value.updatedAt(), id(value.versionNo()));
    }

    private static String id(Long value) {
        return value == null ? null : value.toString();
    }
}
