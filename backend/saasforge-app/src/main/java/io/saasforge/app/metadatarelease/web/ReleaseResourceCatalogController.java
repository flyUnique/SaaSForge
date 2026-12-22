package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.metadatarelease.query.ReleaseResourceCatalogService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.support.RequestParameters;
import jakarta.servlet.http.HttpServletRequest;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/metadata-releases")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode = ReleasePromotionService.BUNDLE_READ, resourceCode = "metadata-release:bundle", scope = DataScopeType.ALL)
public class ReleaseResourceCatalogController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<ReleaseResourceCatalogService> catalogs;
    public ReleaseResourceCatalogController(ObjectProvider<ReleaseResourceCatalogService> catalogs) { this.catalogs = catalogs; }

    @GetMapping("/resource-types")
    public WebResponse<List<MetadataTypeDescriptor>> types(HttpServletRequest request) {
        RequestParameters.requireAllowed(request, Set.of());
        return WebResponse.success(catalog().types(access()));
    }

    @GetMapping("/resources")
    public WebResponse<PageResult<ReleaseResourceCatalogService.Resource>> resources(@RequestParam String resourceType,
            @RequestParam("metadataScope") MetadataScope scope, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize, HttpServletRequest request) {
        RequestParameters.requireAllowed(request, Set.of("resourceType", "metadataScope", "keyword", "pageNo", "pageSize"));
        return WebResponse.success(catalog().resources(access(), resourceType, scope, keyword, PageRequest.of(pageNo, pageSize)));
    }

    @GetMapping("/resources/{type}/{code}/versions")
    public WebResponse<PageResult<ReleaseResourceCatalogService.Version>> versions(@PathVariable String type, @PathVariable String code,
            @RequestParam("metadataScope") MetadataScope scope, @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize, HttpServletRequest request) {
        RequestParameters.requireAllowed(request, Set.of("metadataScope", "pageNo", "pageSize"));
        return WebResponse.success(catalog().versions(access(), type, scope, code, PageRequest.of(pageNo, pageSize)));
    }

    private ReleaseResourceCatalogService catalog() {
        return FeatureAvailability.require(catalogs, "METADATA_RELEASE_UNAVAILABLE", "Metadata release is not configured");
    }
    @GetMapping("/resources/{type}/{code}/versions/{id}")
    public WebResponse<ReleaseResourceCatalogService.Version> version(@PathVariable String type, @PathVariable String code,
            @PathVariable Long id, @RequestParam("metadataScope") MetadataScope scope, HttpServletRequest request) {
        RequestParameters.requireAllowed(request, Set.of("metadataScope"));
        return WebResponse.success(catalog().exactVersion(access(), type, scope, code, id));
    }
    private static ReleaseAccess access() {
        var context = SecurityContextHolder.requireContext();
        return new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(context.actor().actorType(), context.actor().actorId(), null), context);
    }
}
