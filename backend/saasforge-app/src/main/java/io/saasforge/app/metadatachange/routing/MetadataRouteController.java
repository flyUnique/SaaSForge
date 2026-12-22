package io.saasforge.app.metadatachange.routing;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.ActionRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.DecisionView;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.ExplainRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.PolicyView;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.RevisionView;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.RollbackRequest;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.RouteView;
import io.saasforge.app.metadatachange.routing.MetadataRouteWebModels.SaveRequest;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadatarelease.core.routing.RoutePermissions;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/metadata-version-routes/{resourceType}/{resourceKey}")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MetadataRouteController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<RouteService> routes;
    private final MetadataRouteRequestParser parser;
    private final ObjectProvider<io.saasforge.metadatarelease.core.routing.RouteObservationService> observations;
    public MetadataRouteController(ObjectProvider<RouteService> routes, ObjectMapper mapper, ObjectProvider<io.saasforge.metadatarelease.core.routing.RouteObservationService> observations) {
        this.routes = routes;this.observations=observations; this.parser = new MetadataRouteRequestParser(mapper);
    }
    @GetMapping
    @RequirePermission(permissionCode = RoutePermissions.READ, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<RouteView> get(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope) {
        return WebResponse.success(MetadataRouteWebModels.view(service().get(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey))));
    }
    @GetMapping("/revisions")
    @RequirePermission(permissionCode = RoutePermissions.READ, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PageResult<RevisionView>> revisions(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope,
                                                          @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        var page = PageRequest.of(pageNo, pageSize); var identity = identity(scope, resourceType, resourceKey);
        var context = SecurityContextHolder.requireContext(); var service = service();
        return WebResponse.success(PageResult.of(service.revisions(context, identity, page.pageNo(), page.pageSize()).stream()
                .map(MetadataRouteWebModels::revision).toList(), service.countRevisions(context, identity), page));
    }
    @PutMapping
    @RequirePermission(permissionCode = RoutePermissions.WRITE, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PolicyView> save(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope, @RequestBody JsonNode body) {
        SaveRequest request = parser.parse(body, SaveRequest.class);
        if (request.policy() == null) throw RouteChecks.bad("policy is required");
        return WebResponse.success(MetadataRouteWebModels.policy(service().save(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey),
                MetadataRouteRequestParser.expected(request.expectedVersion()), request.policy(), request.reason())));
    }
    @PostMapping("/full-audience")
    @RequirePermission(permissionCode = RoutePermissions.WRITE, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PolicyView> fullAudience(@PathVariable String resourceType,@PathVariable String resourceKey,@RequestParam("metadataScope") String scope,@RequestBody JsonNode body) {
        var request=parser.parse(body,MetadataRouteWebModels.FullAudienceRequest.class);
        return WebResponse.success(MetadataRouteWebModels.policy(service().saveFullAudience(SecurityContextHolder.requireContext(),identity(scope,resourceType,resourceKey),MetadataRouteRequestParser.expected(request.expectedVersion()),request.stableVersion(),request.candidate(),request.dimension(),request.salt(),request.health(),request.reason())));
    }
    @PostMapping("/observe")
    @RequirePermission(permissionCode = RoutePermissions.READ, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<io.saasforge.metadatarelease.core.routing.RouteObservationService.Observation> observe(@PathVariable String resourceType,@PathVariable String resourceKey,@RequestParam("metadataScope") String scope,@RequestBody JsonNode body) {
        var request=parser.parse(body,MetadataRouteWebModels.ObservationRequest.class);
        var context=SecurityContextHolder.requireContext();
        return WebResponse.success(FeatureAvailability.require(observations,"METADATA_ROUTE_OBSERVATION_UNAVAILABLE","Route observation is not configured").observe(context,identity(scope,resourceType,resourceKey),RouteChecks.positive(request.revision(),"revision"),"metadata-route-observe:"+context.sessionId()));
    }
    @PostMapping("/activate")
    @RequirePermission(permissionCode = RoutePermissions.ACTIVATE, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PolicyView> activate(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope, @RequestBody JsonNode body) {
        ActionRequest request = parser.parse(body, ActionRequest.class);
        return WebResponse.success(MetadataRouteWebModels.policy(service().activate(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey),
                MetadataRouteRequestParser.expected(request.expectedVersion()), request.reason())));
    }
    @PostMapping("/pause")
    @RequirePermission(permissionCode = RoutePermissions.PAUSE, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PolicyView> pause(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope, @RequestBody JsonNode body) {
        ActionRequest request = parser.parse(body, ActionRequest.class);
        return WebResponse.success(MetadataRouteWebModels.policy(service().pause(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey),
                MetadataRouteRequestParser.expected(request.expectedVersion()), request.reason())));
    }
    @PostMapping("/rollback")
    @RequirePermission(permissionCode = RoutePermissions.ROLLBACK, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<PolicyView> rollback(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope, @RequestBody JsonNode body) {
        RollbackRequest request = parser.parse(body, RollbackRequest.class);
        return WebResponse.success(MetadataRouteWebModels.policy(service().rollback(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey),
                MetadataRouteRequestParser.expected(request.expectedVersion()), RouteChecks.positive(request.targetRevision(), "targetRevision"), request.reason())));
    }
    @PostMapping("/explain")
    @RequirePermission(permissionCode = RoutePermissions.READ, resourceCode = "metadata:version-route", scope = DataScopeType.ALL)
    public WebResponse<DecisionView> explain(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") String scope, @RequestBody JsonNode body) {
        ExplainRequest request = parser.parse(body, ExplainRequest.class);
        if (request.mode() == null) throw RouteChecks.bad("mode is required");
        var identity = identity(scope, resourceType, resourceKey); var context = SecurityContextHolder.requireContext();
        service().get(context, identity); // Resource management-read permission is independent of execution permission.
        return WebResponse.success(MetadataRouteWebModels.decision(service().resolve(context, identity, request.mode(), request.reference())));
    }
    private MetadataIdentity identity(String scope, String resourceType, String resourceKey) {
        var context = SecurityContextHolder.requireContext();
        final MetadataScope owner;
        try { owner = MetadataScope.valueOf(scope); } catch (RuntimeException failure) { throw RouteChecks.bad("Explicit metadata scope is required"); }
        return new MetadataIdentity(owner, owner == MetadataScope.GLOBAL ? null : context.appId(),
                owner == MetadataScope.TENANT ? context.tenantId() : null, resourceType, resourceKey);
    }
    private RouteService service() { return FeatureAvailability.require(routes, "METADATA_ROUTE_FEATURE_UNAVAILABLE", "Metadata routing is not configured"); }
}
