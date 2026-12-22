package io.saasforge.app.bi.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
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
import java.util.Map;

@RestController
@RequestMapping("/api/v1/bi")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class BiDashboardManagementController extends BiControllerSupport {

    private final ObjectProvider<BiDashboardApplicationService> dashboardService;

    public BiDashboardManagementController(
            ObjectProvider<BiDashboardApplicationService> dashboardService
    ) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/dashboards")
    public WebResponse<PageResult<BiWebMapper.DashboardView>> listDashboards(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String versionStatus,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_READ);
        PageRequest page = page(pageNo, pageSize);
        BiDashboardApplicationService.DashboardPage result = required(dashboardService).page(
                context, keyword, enabled, status(versionStatus), offset(page), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(BiWebMapper::dashboard).toList(),
                result.total(), page));
    }

    @PostMapping("/dashboards")
    public WebResponse<BiWebMapper.DashboardVersionView> createDashboard(
            @RequestBody CreateDashboardRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        return WebResponse.success(BiWebMapper.dashboardVersion(required(dashboardService)
                .create(context, request.toCommand()).draft()));
    }

    @GetMapping("/dashboards/{dashboardId}")
    public WebResponse<BiWebMapper.DashboardView> getDashboard(
            @PathVariable Long dashboardId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_READ);
        return WebResponse.success(BiWebMapper.dashboard(
                required(dashboardService).get(context, dashboardId)));
    }

    @PutMapping("/dashboards/{dashboardId}")
    public WebResponse<Void> updateDashboardMetadata(
            @PathVariable Long dashboardId,
            @RequestBody UpdateMetadataRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        required(dashboardService).updateMetadata(context, request.toCommand(dashboardId));
        return WebResponse.success(null);
    }

    @PostMapping("/dashboards/{dashboardId}/enable")
    public WebResponse<Void> enableDashboard(
            @PathVariable Long dashboardId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_PUBLISH);
        required(dashboardService).enable(context, dashboardId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/dashboards/{dashboardId}/disable")
    public WebResponse<Void> disableDashboard(
            @PathVariable Long dashboardId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_PUBLISH);
        required(dashboardService).disable(context, dashboardId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PutMapping("/dashboards/{dashboardId}/navigation")
    public WebResponse<Void> updateNavigation(
            @PathVariable Long dashboardId,
            @RequestBody NavigationRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_PUBLISH);
        required(dashboardService).updateNavigation(context, new BiDashboardApplicationService
                .NavigationCommand(dashboardId, request.isDefault(), request.displayOrder(),
                request.expectedVersionNo()));
        return WebResponse.success(null);
    }

    @PostMapping("/dashboards/{dashboardId}/drafts")
    public WebResponse<BiWebMapper.DashboardVersionView> createDashboardDraft(
            @PathVariable Long dashboardId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        return WebResponse.success(BiWebMapper.dashboardVersion(
                required(dashboardService).createDraft(context, dashboardId)));
    }

    @GetMapping("/dashboard-versions/{versionId}")
    public WebResponse<BiWebMapper.DashboardVersionView> getDashboardVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_READ);
        return WebResponse.success(BiWebMapper.dashboardVersion(
                required(dashboardService).getVersion(context, versionId)));
    }

    @PutMapping("/dashboard-versions/{versionId}")
    public WebResponse<BiWebMapper.DashboardVersionView> updateDashboardDraft(
            @PathVariable Long versionId,
            @RequestBody UpdateDashboardDraftRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        return WebResponse.success(BiWebMapper.dashboardVersion(required(dashboardService)
                .updateDraft(context, request.toCommand(versionId))));
    }

    @PostMapping("/dashboard-versions/{versionId}/validate")
    public WebResponse<BiWebMapper.ValidationView> validateDashboard(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        return WebResponse.success(BiWebMapper.validation(required(dashboardService).validate(
                context, new BiDashboardApplicationService.ValidateCommand(
                        versionId, request.expectedVersionNo()))));
    }

    @PostMapping("/dashboard-versions/{versionId}/preview")
    public WebResponse<BiWebMapper.DashboardPreviewView> previewDashboard(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        return WebResponse.success(BiWebMapper.dashboardPreview(required(dashboardService).managementPreview(
                context, new BiDashboardApplicationService.PreviewCommand(
                        versionId, request.expectedVersionNo()))));
    }

    @PostMapping("/dashboard-versions/{versionId}/publish")
    public WebResponse<BiWebMapper.DashboardVersionView> publishDashboard(
            @PathVariable Long versionId,
            @RequestBody PublishDashboardRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_PUBLISH);
        return WebResponse.success(BiWebMapper.dashboardVersion(required(dashboardService)
                .publish(context, new BiDashboardApplicationService.PublishCommand(
                        versionId, request.expectedVersionNo(),
                        request.expectedDashboardVersionNo()))));
    }

    @DeleteMapping("/dashboard-versions/{versionId}")
    public WebResponse<Void> discardDashboardDraft(
            @PathVariable Long versionId,
            @RequestParam long expectedVersionNo
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DASHBOARD_WRITE);
        required(dashboardService).discardDraft(
                context, new BiDashboardApplicationService.DiscardDraftCommand(
                        versionId, expectedVersionNo));
        return WebResponse.success(null);
    }

    record ExpectedVersionRequest(long expectedVersionNo) implements BiStrictRequest {
    }

    record PublishDashboardRequest(
            long expectedVersionNo,
            long expectedDashboardVersionNo
    ) implements BiStrictRequest {
    }

    record NavigationRequest(
            boolean isDefault,
            int displayOrder,
            long expectedVersionNo
    ) implements BiStrictRequest {
    }

    record UpdateMetadataRequest(
            String name,
            String description,
            long expectedVersionNo
    ) implements BiStrictRequest {
        BiDashboardApplicationService.UpdateMetadataCommand toCommand(Long dashboardId) {
            return new BiDashboardApplicationService.UpdateMetadataCommand(
                    dashboardId, name, description, expectedVersionNo);
        }
    }

    record CreateDashboardRequest(
            String code,
            String name,
            String description,
            String title,
            String subtitle,
            String versionDescription,
            String viewPermissionCode,
            String rendererType,
            String rendererKey,
            Map<String, Object> rendererConfig,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings
    ) implements BiStrictRequest {
        BiDashboardApplicationService.CreateCommand toCommand() {
            return new BiDashboardApplicationService.CreateCommand(
                    code, name, description, title, subtitle, versionDescription,
                    viewPermissionCode,
                    rendererSpec(rendererType, rendererKey, rendererConfig),
                    layout, widgets, filters, filterBindings);
        }
    }

    record UpdateDashboardDraftRequest(
            long expectedVersionNo,
            String title,
            String subtitle,
            String description,
            String viewPermissionCode,
            String rendererType,
            String rendererKey,
            Map<String, Object> rendererConfig,
            DashboardLayout layout,
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> filterBindings
    ) implements BiStrictRequest {
        BiDashboardApplicationService.UpdateDraftCommand toCommand(Long versionId) {
            return new BiDashboardApplicationService.UpdateDraftCommand(
                    versionId, expectedVersionNo, title, subtitle, description,
                    viewPermissionCode,
                    rendererSpec(rendererType, rendererKey, rendererConfig),
                    layout, widgets, filters, filterBindings);
        }
    }

    private static BiDashboardRendererSpec rendererSpec(
            String rendererType,
            String rendererKey,
            Map<String, Object> rendererConfig
    ) {
        String type = rendererType == null || rendererType.isBlank()
                ? "GRID" : rendererType.trim();
        if ("GRID".equals(type)) {
            return BiDashboardRendererSpec.grid();
        }
        if ("CUSTOM".equals(type)) {
            return BiDashboardRendererSpec.custom(
                    rendererKey,
                    BiWebMapper.jsonObject(rendererConfig == null ? Map.of() : rendererConfig));
        }
        throw new IllegalArgumentException("rendererType is invalid");
    }
}
