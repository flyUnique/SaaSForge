package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.execution.ReportRendererSnapshotView;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportApplicationService;
import io.saasforge.reporting.application.management.ReportManagementQueryService;
import io.saasforge.reporting.application.management.ReportExportPage;
import io.saasforge.reporting.application.management.ReportExportPageQuery;
import io.saasforge.reporting.application.management.ReportSnapshotPage;
import io.saasforge.reporting.application.management.ReportSnapshotPageQuery;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.time.Instant;

@RestController
@RequestMapping("/api/v1/report-snapshots")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportSnapshotController extends ReportingControllerSupport {

    private final ObjectProvider<ReportSnapshotApplicationService> snapshotService;
    private final ObjectProvider<ReportExportApplicationService> exportService;
    private final ObjectProvider<ReportManagementQueryService> managementQueryService;

    public ReportSnapshotController(
            ObjectProvider<ReportSnapshotApplicationService> snapshotService,
            ObjectProvider<ReportExportApplicationService> exportService,
            ObjectProvider<ReportManagementQueryService> managementQueryService
    ) {
        this.snapshotService = snapshotService;
        this.exportService = exportService;
        this.managementQueryService = managementQueryService;
    }

    @GetMapping
    public WebResponse<PageResult<SnapshotListItemView>> listSnapshots(
            @RequestParam(required = false) Long reportDefinitionId,
            @RequestParam(required = false) Long reportVersionId,
            @RequestParam(required = false) Boolean shared,
            @RequestParam(required = false) ReportExportStatus exportStatus,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest page = page(pageNo, pageSize);
        ReportSnapshotPage result = required(managementQueryService).pageSnapshots(context(),
                new ReportSnapshotPageQuery(reportDefinitionId, reportVersionId, shared, exportStatus,
                        createdFrom, createdTo, (int) page.offset(), page.pageSize()));
        return WebResponse.success(pageResult(result.items(), result.total(), page, SnapshotListItemView::from));
    }

    @PostMapping("/{snapshotId}/exports")
    public WebResponse<ReportingWebMapper.ExportView> createExport(
            @PathVariable Long snapshotId, @RequestBody CreateSnapshotExportRequest request) {
        return WebResponse.success(ReportingWebMapper.export(required(exportService).submit(context(),
                new ReportExportApplicationService.SubmitReportExportCommand(snapshotId, request.format(), request.idempotencyKey()))));
    }

    @GetMapping("/{snapshotId}/exports")
    public WebResponse<PageResult<SnapshotExportListItemView>> listSnapshotExports(
            @PathVariable Long snapshotId,
            @RequestParam(required = false) ReportExportStatus status,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest page = page(pageNo, pageSize);
        ReportExportPage result = required(managementQueryService).pageSnapshotExports(context(), snapshotId,
                new ReportExportPageQuery(status, (int) page.offset(), page.pageSize()));
        return WebResponse.success(pageResult(result.items(), result.total(), page, SnapshotExportListItemView::from));
    }

    @GetMapping("/{snapshotId}/exports/{exportId}")
    public WebResponse<ReportingWebMapper.ExportView> getExport(@PathVariable Long snapshotId, @PathVariable Long exportId) {
        return WebResponse.success(ReportingWebMapper.export(required(exportService).get(context(), snapshotId, exportId)));
    }

    @GetMapping("/{snapshotId}")
    public WebResponse<ReportingWebMapper.SnapshotView> get(@PathVariable Long snapshotId) {
        SecurityContext context = context();
        ReportSnapshotApplicationService service = required(snapshotService);
        ReportSnapshotApplicationService.ViewerResult viewerResult = service.getForViewer(context, snapshotId);
        ReportRendererSnapshotView rendererSnapshot = viewerResult.rendererSnapshot();
        if (rendererSnapshot.presentation().viewType() == ReportViewType.CUSTOM) {
            return WebResponse.success(ReportingWebMapper.snapshot(rendererSnapshot));
        }
        return WebResponse.success(ReportingWebMapper.snapshot(viewerResult.snapshotResult()));
    }

    @GetMapping("/{snapshotId}/slots/{slotKey}")
    public WebResponse<PageResult<ReportingWebMapper.TablePageRowView>> slot(
            @PathVariable Long snapshotId,
            @PathVariable String slotKey,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportSlotPage result = required(snapshotService).pageTableSlot(
                context, snapshotId, slotKey, page.pageNo(), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(ReportingWebMapper::tablePageRow).toList(),
                result.total(),
                page
        ));
    }

    @GetMapping("/{snapshotId}/viewer")
    public WebResponse<ReportingWebMapper.SharedSnapshotView> viewer(@PathVariable Long snapshotId) {
        return WebResponse.success(ReportingWebMapper.viewerSnapshot(
                required(snapshotService).getLightweightForViewer(context(), snapshotId)));
    }

    @GetMapping("/{snapshotId}/regions/{regionKey}")
    public WebResponse<PageResult<ReportingWebMapper.RepeatRowView>> region(
            @PathVariable Long snapshotId,
            @PathVariable String regionKey,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest page = page(pageNo, pageSize);
        ReportRegionPage result = required(snapshotService).pageRegion(
                context(), snapshotId, regionKey, page.pageNo(), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(ReportingWebMapper::repeatRow).toList(), result.total(), page));
    }
}

record SnapshotListItemView(String id, String executionId, String reportDefinitionId, String reportCode,
                            String reportName, String reportVersionId, Integer reportRevisionNo,
                            String reportVersionStatus, boolean shared, java.time.Instant createdAt,
                            java.util.List<SnapshotExportMetadataView> exports) {
    static SnapshotListItemView from(ReportSnapshotPage.Item value) {
        return new SnapshotListItemView(id(value.id()), id(value.executionId()), id(value.reportDefinitionId()),
                value.reportCode(), value.reportName(), id(value.reportVersionId()), value.reportRevisionNo(),
                value.reportVersionStatus(), value.shared(), value.createdAt(),
                value.exports().stream().map(SnapshotExportMetadataView::from).toList());
    }
    private static String id(Long value) { return value == null ? null : value.toString(); }
}

record SnapshotExportMetadataView(String id, String format, String status, java.time.Instant createdAt,
                                  java.time.Instant finishedAt) {
    static SnapshotExportMetadataView from(ReportSnapshotPage.ExportItem value) {
        return new SnapshotExportMetadataView(value.id().toString(), value.format(), value.status(), value.createdAt(), value.finishedAt());
    }
}

record SnapshotExportListItemView(String id, String snapshotId, String format, String status, String asyncJobId,
                                  java.time.Instant createdAt, java.time.Instant finishedAt, String versionNo) {
    static SnapshotExportListItemView from(ReportExportPage.Item value) {
        return new SnapshotExportListItemView(value.id().toString(), value.snapshotId().toString(), value.format().name(),
                value.status().name(), value.asyncJobId().toString(), value.createdAt(), value.finishedAt(),
                value.versionNo().toString());
    }
}

record CreateSnapshotExportRequest(ReportExportFormat format, String idempotencyKey) implements ReportingStrictRequest {
    CreateSnapshotExportRequest {
        idempotencyKey = idempotencyKey == null ? UUID.randomUUID().toString()
                : ReportingStrictRequest.idempotencyKey(idempotencyKey);
    }
}
