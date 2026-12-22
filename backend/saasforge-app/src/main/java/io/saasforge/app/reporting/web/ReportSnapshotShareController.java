package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.share.CreateReportSnapshotShareCommand;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/report-snapshots")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportSnapshotShareController extends ReportingControllerSupport {
    private final ObjectProvider<ReportSnapshotShareApplicationService> service;
    public ReportSnapshotShareController(ObjectProvider<ReportSnapshotShareApplicationService> service) { this.service = service; }
    @PostMapping("/{snapshotId}/shares") public WebResponse<ReportSnapshotShareApplicationService.ShareView> create(@PathVariable Long snapshotId, @RequestBody CreateShareRequest request) { return WebResponse.success(required(service).create(context(), new CreateReportSnapshotShareCommand(snapshotId, request.expiresAt(), request.allowedViewType()))); }
    @GetMapping("/{snapshotId}/shares") public WebResponse<PageResult<ReportSnapshotShareApplicationService.ShareView>> list(@PathVariable Long snapshotId, @RequestParam(required=false) Integer pageNo, @RequestParam(required=false) Integer pageSize) { PageRequest page=page(pageNo,pageSize); var result=required(service).list(context(), snapshotId, page.pageSize(), (long)(page.pageNo()-1)*page.pageSize()); return WebResponse.success(PageResult.of(result.items(), result.total(), page)); }
    @PostMapping("/{snapshotId}/shares/{shareId}/revoke") public WebResponse<ReportSnapshotShareApplicationService.ShareView> revoke(@PathVariable Long snapshotId, @PathVariable Long shareId, @RequestBody RevokeShareRequest request) { return WebResponse.success(required(service).revoke(context(), snapshotId, shareId, request.expectedVersionNo())); }
    public record CreateShareRequest(Instant expiresAt, ReportViewType allowedViewType) implements ReportingStrictRequest { }
    public record RevokeShareRequest(Long expectedVersionNo) implements ReportingStrictRequest { }
}
