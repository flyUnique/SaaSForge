package io.saasforge.app.bi.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.chart.BiChartData;
import io.saasforge.bi.application.chart.BiDimensionFilter;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/bi")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class BiChartController extends BiControllerSupport {

    private final ObjectProvider<BiChartApplicationService> chartService;

    public BiChartController(
            ObjectProvider<BiChartApplicationService> chartService
    ) {
        this.chartService = chartService;
    }

    @GetMapping("/charts")
    public WebResponse<PageResult<BiWebMapper.ChartView>> listCharts(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String versionStatus,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_READ);
        PageRequest page = page(pageNo, pageSize);
        BiChartApplicationService.ChartPage result = required(chartService).page(
                context, keyword, enabled, status(versionStatus), offset(page), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(BiWebMapper::chart).toList(),
                result.total(), page));
    }

    @PostMapping("/charts")
    public WebResponse<BiWebMapper.ChartVersionView> createChart(
            @RequestBody CreateChartRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        return WebResponse.success(BiWebMapper.chartVersion(required(chartService)
                .create(context, request.toCommand()).draft()));
    }

    @GetMapping("/charts/{chartId}")
    public WebResponse<BiWebMapper.ChartView> getChart(@PathVariable Long chartId) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_READ);
        return WebResponse.success(BiWebMapper.chart(
                required(chartService).get(context, chartId)));
    }

    @PutMapping("/charts/{chartId}")
    public WebResponse<Void> updateChartMetadata(
            @PathVariable Long chartId,
            @RequestBody UpdateMetadataRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        required(chartService).updateMetadata(context, request.toCommand(chartId));
        return WebResponse.success(null);
    }

    @PostMapping("/charts/{chartId}/enable")
    public WebResponse<Void> enableChart(
            @PathVariable Long chartId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_PUBLISH);
        required(chartService).enable(context, chartId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/charts/{chartId}/disable")
    public WebResponse<Void> disableChart(
            @PathVariable Long chartId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_PUBLISH);
        required(chartService).disable(context, chartId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/charts/{chartId}/drafts")
    public WebResponse<BiWebMapper.ChartVersionView> createChartDraft(
            @PathVariable Long chartId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        return WebResponse.success(BiWebMapper.chartVersion(
                required(chartService).createDraft(context, chartId)));
    }

    @GetMapping("/chart-versions/{versionId}")
    public WebResponse<BiWebMapper.ChartVersionView> getChartVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_READ);
        return WebResponse.success(BiWebMapper.chartVersion(
                required(chartService).getVersion(context, versionId)));
    }

    @PutMapping("/chart-versions/{versionId}")
    public WebResponse<BiWebMapper.ChartVersionView> updateChartDraft(
            @PathVariable Long versionId,
            @RequestBody UpdateChartDraftRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        return WebResponse.success(BiWebMapper.chartVersion(required(chartService)
                .updateDraft(context, request.toCommand(versionId))));
    }

    @PostMapping("/chart-versions/{versionId}/validate")
    public WebResponse<BiWebMapper.ValidationView> validateChart(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        return WebResponse.success(BiWebMapper.validation(required(chartService).validate(
                context, new BiChartApplicationService.ValidateCommand(
                        versionId, request.expectedVersionNo()))));
    }

    @PostMapping("/chart-versions/{versionId}/preview")
    public WebResponse<BiChartData> previewChart(
            @PathVariable Long versionId,
            @RequestBody PreviewChartRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        return WebResponse.success(required(chartService).preview(
                context, request.toCommand(versionId)));
    }

    @PostMapping("/chart-versions/{versionId}/publish")
    public WebResponse<BiWebMapper.ChartVersionView> publishChart(
            @PathVariable Long versionId,
            @RequestBody PublishChartRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_PUBLISH);
        return WebResponse.success(BiWebMapper.chartVersion(required(chartService).publish(
                context, new BiChartApplicationService.PublishCommand(
                        versionId, request.expectedVersionNo(),
                        request.expectedChartVersionNo()))));
    }

    @DeleteMapping("/chart-versions/{versionId}")
    public WebResponse<Void> discardChartDraft(
            @PathVariable Long versionId,
            @RequestParam long expectedVersionNo
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.CHART_WRITE);
        required(chartService).discardDraft(
                context, new BiChartApplicationService.DiscardDraftCommand(
                        versionId, expectedVersionNo));
        return WebResponse.success(null);
    }

    record ExpectedVersionRequest(long expectedVersionNo) implements BiStrictRequest {
    }

    record PublishChartRequest(
            long expectedVersionNo,
            long expectedChartVersionNo
    ) implements BiStrictRequest {
    }

    record UpdateMetadataRequest(
            String name,
            String description,
            long expectedVersionNo
    ) implements BiStrictRequest {
        BiChartApplicationService.UpdateMetadataCommand toCommand(Long chartId) {
            return new BiChartApplicationService.UpdateMetadataCommand(
                    chartId, name, description, expectedVersionNo);
        }
    }

    record CreateChartRequest(
            String code,
            String name,
            String description,
            Long datasetVersionId,
            BiChartType chartType,
            List<DimensionBindingRequest> dimensions,
            List<MetricBindingRequest> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) implements BiStrictRequest {
        BiChartApplicationService.CreateCommand toCommand() {
            return new BiChartApplicationService.CreateCommand(
                    code, name, description, datasetVersionId, chartType,
                    bindings(dimensions),
                    metricBindings(metrics),
                    sort, topN, style);
        }
    }

    record UpdateChartDraftRequest(
            long expectedVersionNo,
            Long datasetVersionId,
            BiChartType chartType,
            List<DimensionBindingRequest> dimensions,
            List<MetricBindingRequest> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) implements BiStrictRequest {
        BiChartApplicationService.UpdateDraftCommand toCommand(Long versionId) {
            return new BiChartApplicationService.UpdateDraftCommand(
                    versionId, expectedVersionNo, datasetVersionId, chartType,
                    bindings(dimensions),
                    metricBindings(metrics),
                    sort, topN, style);
        }
    }

    record DimensionBindingRequest(
            Long dimensionVersionId,
            BiChartDimensionRole role,
            TimeGranularity timeGranularity
    ) implements BiStrictRequest {
        BiChartApplicationService.DimensionBindingCommand toCommand() {
            return new BiChartApplicationService.DimensionBindingCommand(
                    dimensionVersionId, role, timeGranularity);
        }
    }

    record MetricBindingRequest(
            Long metricVersionId,
            BiChartMetricRole role
    ) implements BiStrictRequest {
        BiChartApplicationService.MetricBindingCommand toCommand() {
            return new BiChartApplicationService.MetricBindingCommand(metricVersionId, role);
        }
    }

    private static List<BiChartApplicationService.DimensionBindingCommand> bindings(
            List<DimensionBindingRequest> requests
    ) {
        return requests == null
                ? List.of()
                : requests.stream().map(DimensionBindingRequest::toCommand).toList();
    }

    private static List<BiChartApplicationService.MetricBindingCommand> metricBindings(
            List<MetricBindingRequest> requests
    ) {
        return requests == null
                ? List.of()
                : requests.stream().map(MetricBindingRequest::toCommand).toList();
    }

    record PreviewChartRequest(
            long expectedVersionNo,
            List<BiDimensionFilter> filters,
            BiDatasetQueryResult result
    ) implements BiStrictRequest {
        BiChartApplicationService.PreviewCommand toCommand(Long versionId) {
            return new BiChartApplicationService.PreviewCommand(
                    versionId, expectedVersionNo, filters == null ? List.of() : filters, result);
        }
    }
}
