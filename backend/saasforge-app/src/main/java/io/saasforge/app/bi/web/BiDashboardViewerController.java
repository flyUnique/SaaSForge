package io.saasforge.app.bi.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.common.BiErrorCode;
import io.saasforge.bi.application.common.BiException;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiFilterValue;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiExportFileReference;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/bi")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class BiDashboardViewerController extends BiControllerSupport {

    private final ObjectProvider<PublishedDashboardQueryService> dashboardQueryService;
    private final ObjectProvider<BiCsvExportService> csvExportService;
    private final ObjectProvider<BiPngAuthorizationService> pngAuthorizationService;

    public BiDashboardViewerController(
            ObjectProvider<PublishedDashboardQueryService> dashboardQueryService,
            ObjectProvider<BiCsvExportService> csvExportService,
            ObjectProvider<BiPngAuthorizationService> pngAuthorizationService
    ) {
        this.dashboardQueryService = dashboardQueryService;
        this.csvExportService = csvExportService;
        this.pngAuthorizationService = pngAuthorizationService;
    }

    @GetMapping("/dashboards/published")
    public WebResponse<List<BiDashboardDefinitionView>> listPublishedDashboards() {
        SecurityContext context = requireViewer();
        return WebResponse.success(required(dashboardQueryService).listPublished(context));
    }

    @GetMapping("/dashboards/{dashboardCode}/published")
    public WebResponse<BiDashboardDefinitionView> getPublishedDashboard(
            @PathVariable String dashboardCode
    ) {
        SecurityContext context = requireViewer();
        return WebResponse.success(required(dashboardQueryService)
                .getPublished(context, dashboardCode));
    }

    @PostMapping("/dashboards/{dashboardCode}/query")
    public WebResponse<BiDashboardQueryResult> queryDashboard(
            @PathVariable String dashboardCode,
            @RequestBody BiDashboardQueryRequest request
    ) {
        SecurityContext context = requireViewer();
        return WebResponse.success(required(dashboardQueryService)
                .query(context, request.toCommand(dashboardCode)));
    }

    @PostMapping("/dashboards/{dashboardCode}/exports/csv")
    public WebResponse<BiExportFileReference> exportCsv(
            @PathVariable String dashboardCode,
            @RequestBody BiDashboardQueryRequest request
    ) {
        SecurityContext context = requireExport();
        return WebResponse.success(required(csvExportService)
                .export(context, request.toExportCommand(dashboardCode)));
    }

    @PostMapping("/dashboards/{dashboardCode}/exports/png-authorizations")
    public WebResponse<PngAuthorizationResponse> authorizePng(
            @PathVariable String dashboardCode,
            @RequestBody PngAuthorizationRequest request
    ) {
        SecurityContext context = requireExport();
        BiPngAuthorizationService.Authorization authorization =
                required(pngAuthorizationService).authorize(
                        context, dashboardCode, request.requiredRevision());
        return WebResponse.success(PngAuthorizationResponse.from(authorization));
    }

    private SecurityContext requireViewer() {
        SecurityContext context = SecurityContextHolder.requireContext();
        requirePermission(context, BiPermissionCodes.DASHBOARD_VIEW);
        return context;
    }

    private SecurityContext requireExport() {
        SecurityContext context = requireViewer();
        requirePermission(context, BiPermissionCodes.DASHBOARD_EXPORT);
        return context;
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        if (context == null
                || context.authMethod() != AuthenticationMethod.BEARER
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.appId() == null
                || context.appId() <= 0
                || context.tenantId() == null
                || context.tenantId() <= 0) {
            throw new BiRuntimeException("BI_CONTEXT_INVALID", "BI viewer context is required");
        }
        if (!context.hasPermission(permissionCode)) {
            throw BiException.forbidden(BiErrorCode.BI_PERMISSION_DENIED);
        }
    }

    public record BiDashboardQueryRequest(
            Integer expectedRevision,
            Map<String, BiFilterValue> filters,
            Set<String> widgetKeys,
            Boolean forceRefresh
    ) implements BiStrictRequest {

        BiDashboardQueryCommand toCommand(String dashboardCode) {
            return new BiDashboardQueryCommand(
                    dashboardCode,
                    expectedRevision,
                    filters == null ? Map.of() : filters,
                    widgetKeys == null ? Set.of() : widgetKeys,
                    Boolean.TRUE.equals(forceRefresh));
        }

        BiDashboardQueryCommand toExportCommand(String dashboardCode) {
            if (expectedRevision == null) {
                throw BiException.invalidRequest("Dashboard revision is required");
            }
            return toCommand(dashboardCode);
        }
    }

    public record PngAuthorizationRequest(Integer expectedRevision) implements BiStrictRequest {
        int requiredRevision() {
            if (expectedRevision == null) {
                throw BiException.invalidRequest("Dashboard revision is required");
            }
            return expectedRevision;
        }
    }

    public record PngAuthorizationResponse(String authorizationId, Instant expiresAt) {
        static PngAuthorizationResponse from(BiPngAuthorizationService.Authorization authorization) {
            return new PngAuthorizationResponse(
                    authorization.authorizationId(), authorization.expiresAt());
        }
    }
}
