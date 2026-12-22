package io.saasforge.app.bi.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.PublicApi;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.common.BiErrorCode;
import io.saasforge.bi.application.common.BiException;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.BiDashboardQueryCommand;
import io.saasforge.bi.application.dashboard.BiDashboardQueryResult;
import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.bi.application.dashboard.BiFilterValue;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.sharelink.application.CreateResourceShareLinkCommand;
import io.saasforge.sharelink.application.CreatedResourceShareLink;
import io.saasforge.sharelink.application.ResolvedResourceShareLink;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
public class BiDashboardShareController extends BiControllerSupport {

    private static final String SCENARIO = "BI_DASHBOARD_VIEW";
    private static final String RESOURCE_TYPE = "BI_DASHBOARD";

    private final ObjectProvider<PublishedDashboardQueryService> dashboardQueryService;
    private final ObjectProvider<ResourceShareLinkApplicationService> shareLinkService;
    private final ObjectProvider<BiDashboardShareAuthorityService> shareAuthority;

    public BiDashboardShareController(
            ObjectProvider<PublishedDashboardQueryService> dashboardQueryService,
            ObjectProvider<ResourceShareLinkApplicationService> shareLinkService,
            ObjectProvider<BiDashboardShareAuthorityService> shareAuthority
    ) {
        this.dashboardQueryService = dashboardQueryService;
        this.shareLinkService = shareLinkService;
        this.shareAuthority = shareAuthority;
    }

    @PostMapping("/bi/dashboards/{dashboardCode}/share-links")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    public WebResponse<CreatedResourceShareLink> createDashboardShareLink(
            @PathVariable String dashboardCode,
            @RequestBody CreateDashboardShareRequest request
    ) {
        SecurityContext context = requireDashboardViewer();
        int expectedRevision = request.requiredRevision();
        var prepared = required(shareAuthority).prepare(context, dashboardCode, expectedRevision);
        BiDashboardDefinitionView definition = prepared.definition();
        return WebResponse.success(required(shareLinkService).create(
                context,
                new CreateResourceShareLinkCommand(
                        SCENARIO,
                        RESOURCE_TYPE,
                        definition.dashboardCode(),
                        definition.dashboardVersionId(),
                        definition.revisionNo(),
                        request.expiresAt(),
                        prepared.payload()
                )
        ));
    }

    @GetMapping("/public/share-links/{token}/bi-dashboard")
    @PublicApi
    public WebResponse<BiDashboardDefinitionView> getSharedDashboard(
            @PathVariable String token
    ) {
        ResolvedResourceShareLink share = resolveDashboardShare(token);
        return WebResponse.success(required(dashboardQueryService).getShared(
                shareContext(share),
                share.resourceCode(),
                share.resourceVersionId(),
                share.resourceRevision()
        ));
    }

    @PostMapping("/public/share-links/{token}/bi-dashboard/query")
    @PublicApi
    public WebResponse<BiDashboardQueryResult> querySharedDashboard(
            @PathVariable String token,
            @RequestBody SharedDashboardQueryRequest request
    ) {
        ResolvedResourceShareLink share = resolveDashboardShare(token);
        return WebResponse.success(required(dashboardQueryService).queryShared(
                shareContext(share),
                request.toCommand(share.resourceCode(), share.resourceRevision()),
                share.resourceVersionId(),
                share.resourceRevision()
        ));
    }

    private ResolvedResourceShareLink resolveDashboardShare(String token) {
        return required(shareLinkService).resolve(token, SCENARIO, RESOURCE_TYPE);
    }

    private SecurityContext requireDashboardViewer() {
        SecurityContext context = SecurityContextHolder.requireContext();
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
        if (!context.hasPermission(BiPermissionCodes.DASHBOARD_VIEW)) {
            throw BiException.forbidden(BiErrorCode.BI_PERMISSION_DENIED);
        }
        return context;
    }

    private SecurityContext shareContext(ResolvedResourceShareLink share) {
        return required(shareAuthority).authorize(new BiDashboardShareAuthorityService.ShareReference(
                share.shareLinkId(), share.appId(), share.appCode(), share.tenantId(), share.createdBy(),
                share.resourceCode(), share.resourceVersionId(), share.resourceRevision(), share.expiresAt(),
                share.extensionPayload()));
    }

    public record CreateDashboardShareRequest(
            Integer expectedRevision,
            Instant expiresAt
    ) implements BiStrictRequest {

        int requiredRevision() {
            if (expectedRevision == null || expectedRevision <= 0) {
                throw new BiRuntimeException(
                        "BI_DASHBOARD_REVISION_REQUIRED",
                        "Dashboard revision is required"
                );
            }
            return expectedRevision;
        }
    }

    public record SharedDashboardQueryRequest(
            Map<String, BiFilterValue> filters,
            Set<String> widgetKeys,
            boolean forceRefresh
    ) implements BiStrictRequest {

        BiDashboardQueryCommand toCommand(String dashboardCode, Integer revision) {
            return new BiDashboardQueryCommand(
                    dashboardCode,
                    revision,
                    filters == null ? Map.of() : filters,
                    widgetKeys == null ? Set.of() : widgetKeys,
                    forceRefresh
            );
        }
    }
}
