package io.saasforge.app.cache.web;

import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.adapter.redis.CacheRedisCoordinator;
import io.saasforge.cache.autoconfigure.CacheProperties;
import io.saasforge.cache.core.CacheNodeStatus;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/cache/runtime")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class CacheRuntimeController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<CacheRedisCoordinator> nodes;
    private final ObjectProvider<CachePolicyMetadataAccessPolicy> access;
    private final ObjectProvider<CacheProperties> properties;
    private final Clock clock;
    public CacheRuntimeController(ObjectProvider<CacheRedisCoordinator> nodes, ObjectProvider<CachePolicyMetadataAccessPolicy> access, ObjectProvider<CacheProperties> properties, Clock clock) { this.nodes = nodes; this.access = access; this.properties = properties; this.clock = clock; }
    public record NodeView(String nodeId, boolean current, Instant observedAt, Instant verifiedAt, long appliedRevision, String status, String failureCode) { }
    public record RuntimeView(String clusterStatus, List<NodeView> observedNodes) { }
    @GetMapping
    @RequirePermission(permissionCode = "cache:runtime:read", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<RuntimeView> status(@io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope) {
        var context = SecurityContextHolder.requireContext(); var target = CachePolicyScope.from(context, scope);
        required(access).requireRuntime(context); required(access).requireRead(context, target.identity("runtime"));
        var coordinator = required(nodes); String current = coordinator.current().nodeId();
        return WebResponse.success(new RuntimeView("UNKNOWN", coordinator.observations().stream().map(node -> view(node, target, current)).toList()));
    }
    private NodeView view(CacheNodeStatus node, CachePolicyScope scope, String current) {
        boolean fresh = node.initialized() && !node.unsafe() && clock.instant().isBefore(node.verifiedAt().plus(required(properties).maximumStale()));
        return new NodeView(node.nodeId(), node.nodeId().equals(current), node.observedAt(), node.verifiedAt(), node.appliedRevisions().getOrDefault(CacheNodeStatus.scopeKey(scope), 0L),
                !fresh ? "OFF" : node.failureCode() == null ? "APPLIED" : "STALE", node.failureCode());
    }
    private static <T> T required(ObjectProvider<T> provider) { return FeatureAvailability.require(provider, "CACHE_FEATURE_UNAVAILABLE", "Cache feature is not configured"); }
}
