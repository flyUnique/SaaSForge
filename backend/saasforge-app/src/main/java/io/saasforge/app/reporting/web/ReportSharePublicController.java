package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.reporting.application.share.ReportSnapshotShareApplicationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/report-shares")
public class ReportSharePublicController extends ReportingControllerSupport {

    private final ObjectProvider<ReportSnapshotShareApplicationService> service;

    public ReportSharePublicController(ObjectProvider<ReportSnapshotShareApplicationService> service) {
        this.service = service;
    }

    @PublicApi
    @GetMapping("/{token}/viewer")
    public WebResponse<ReportingWebMapper.SharedSnapshotView> viewer(@PathVariable String token) {
        return WebResponse.success(ReportingWebMapper.sharedSnapshot(required(service).resolvePublicViewer(token)));
    }

    @PublicApi
    @GetMapping("/{token}/slots/{slotKey}")
    public WebResponse<PageResult<ReportingWebMapper.TablePageRowView>> slot(
            @PathVariable String token, @PathVariable String slotKey,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        PageRequest page = page(pageNo, pageSize);
        var value = required(service).pagePublicSlot(token, slotKey, page.pageNo(), page.pageSize());
        return WebResponse.success(PageResult.of(value.items().stream().map(ReportingWebMapper::tablePageRow).toList(),
                value.total(), page));
    }

    @PublicApi
    @GetMapping("/{token}/regions/{regionKey}")
    public WebResponse<PageResult<ReportingWebMapper.RepeatRowView>> region(
            @PathVariable String token, @PathVariable String regionKey,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        PageRequest page = page(pageNo, pageSize);
        var value = required(service).pagePublicRegion(token, regionKey, page.pageNo(), page.pageSize());
        return WebResponse.success(PageResult.of(value.items().stream().map(ReportingWebMapper::repeatRow).toList(),
                value.total(), page));
    }
}
