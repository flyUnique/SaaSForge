package io.saasforge.app.reporting.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/reports/catalog")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ReportCatalogController extends ReportingControllerSupport {

    private final ObjectProvider<ReportCatalogApplicationService> catalogService;
    private final ObjectProvider<ReportRendererCatalog> rendererCatalog;
    private final ObjectProvider<ReportAccessPolicy> accessPolicy;

    public ReportCatalogController(
            ObjectProvider<ReportCatalogApplicationService> catalogService,
            ObjectProvider<ReportRendererCatalog> rendererCatalog,
            ObjectProvider<ReportAccessPolicy> accessPolicy
    ) {
        this.catalogService = catalogService;
        this.rendererCatalog = rendererCatalog;
        this.accessPolicy = accessPolicy;
    }

    @GetMapping("/datasets")
    public WebResponse<PageResult<ReportingWebMapper.DatasetCatalogView>> datasets(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportCatalogPage<ReportDatasetContract> result = required(catalogService).pageDatasets(
                context,
                new ReportCatalogApplicationService.DatasetCatalogQuery(
                        keyword, offset(page), page.pageSize())
        );
        return WebResponse.success(pageResult(
                result.items(), result.total(), page, ReportingWebMapper::dataset));
    }

    @GetMapping("/datasets/{datasetVersionId}")
    public WebResponse<ReportingWebMapper.DatasetCatalogView> dataset(@PathVariable Long datasetVersionId) {
        if (datasetVersionId <= 0) {
            throw ReportingStrictRequest.invalidRequest();
        }
        ReportDatasetContract result = required(catalogService).dataset(context(), datasetVersionId);
        return WebResponse.success(ReportingWebMapper.dataset(result));
    }

    @GetMapping("/datasets/{datasetVersionId}/binding")
    public WebResponse<ReportingWebMapper.DatasetCatalogView> boundDataset(
            @PathVariable Long datasetVersionId, @RequestParam Long reportId, @RequestParam Long reportVersionId
    ) {
        if (datasetVersionId <= 0 || reportId <= 0 || reportVersionId <= 0) {
            throw ReportingStrictRequest.invalidRequest();
        }
        ReportDatasetContract result = required(catalogService).boundDataset(
                context(), reportId, reportVersionId, datasetVersionId);
        return WebResponse.success(ReportingWebMapper.dataset(result));
    }

    @GetMapping("/metrics")
    public WebResponse<PageResult<ReportingWebMapper.MetricCatalogView>> metrics(
            @RequestParam(required = false) Long datasetId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = context();
        PageRequest page = page(pageNo, pageSize);
        ReportCatalogApplicationService.MetricCatalogQuery query;
        try {
            query = new ReportCatalogApplicationService.MetricCatalogQuery(
                    datasetId, keyword, offset(page), page.pageSize());
        } catch (IllegalArgumentException exception) {
            throw ReportingStrictRequest.invalidRequest(exception);
        }
        ReportCatalogPage<ReportMetricContract> result = required(catalogService).pageMetrics(
                context, query);
        return WebResponse.success(pageResult(
                result.items(), result.total(), page, ReportingWebMapper::metric));
    }

    @GetMapping("/functions")
    public WebResponse<List<ReportingWebMapper.FunctionCatalogView>> functions() {
        SecurityContext context = context();
        return WebResponse.success(required(catalogService).functions(context).stream()
                .map(ReportingWebMapper::function)
                .toList());
    }

    @GetMapping("/renderers")
    public WebResponse<List<ReportingWebMapper.RendererDefinitionView>> renderers() {
        SecurityContext context = context();
        required(accessPolicy).requireDefinitionManagement(context, ReportingPermissionCodes.RENDERER_READ);
        return WebResponse.success(required(rendererCatalog).definitions().stream()
                .map(ReportingWebMapper::rendererDefinition)
                .toList());
    }

    @GetMapping("/limits")
    public WebResponse<ReportingWebMapper.LimitsView> limits() {
        SecurityContext context = context();
        return WebResponse.success(ReportingWebMapper.limits(
                required(catalogService).limits(context)));
    }
}
