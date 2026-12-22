package io.saasforge.app.iam.web;

import io.saasforge.app.iam.application.IamInitializationHistoryService;
import io.saasforge.app.metadatachange.web.MetadataRevisionView;
import io.saasforge.app.metadatachange.web.MetadataRevisionViews;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/iam/tenant-app-initialization/templates/{templateId}/history")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class IamInitializationHistoryController {
    private final ObjectProvider<IamInitializationHistoryService> services;
    public IamInitializationHistoryController(ObjectProvider<IamInitializationHistoryService> services) { this.services = services; }
    @GetMapping
    public WebResponse<PageResult<MetadataRevisionView>> list(@PathVariable Long templateId,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        var request = PageRequest.of(pageNo, pageSize);
        var page = service().list(SecurityContextHolder.requireContext(), templateId, request.pageNo(), request.pageSize());
        return WebResponse.success(PageResult.of(page.items().stream().map(r -> view(r, page.currentRevisionId())).toList(), page.total(), request));
    }
    @GetMapping("/{revisionId}")
    public WebResponse<MetadataRevisionView> get(@PathVariable Long templateId, @PathVariable Long revisionId) {
        var detail = service().get(SecurityContextHolder.requireContext(), templateId, revisionId);
        return WebResponse.success(view(detail.revision(), detail.currentRevisionId()));
    }
    @GetMapping("/compare")
    public WebResponse<MetadataComparison> compare(@PathVariable Long templateId, @RequestParam Long leftId, @RequestParam Long rightId) {
        return WebResponse.success(service().compare(SecurityContextHolder.requireContext(), templateId, leftId, rightId));
    }
    private IamInitializationHistoryService service() {
        return FeatureAvailability.require(services, "IAM_INITIALIZATION_HISTORY_UNAVAILABLE", "Initialization history unavailable");
    }
    private static MetadataRevisionView view(MetadataRevision r, Long head) {
        return MetadataRevisionViews.of(r, head, false);
    }
}
