package io.saasforge.app.cache.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.application.CachePolicyRefreshService;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicySaveResult;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.redisson.api.RedissonClient;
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
import java.util.Set;

@RestController
@RequestMapping("/api/v1/cache")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class CachePolicyController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<CachePolicyManagementService> services;
    private final ObjectProvider<CachePolicyRefreshService> refreshers;
    private final ObjectProvider<CacheSceneRegistry> scenes;
    private final ObjectProvider<CachePolicyMetadataAccessPolicy> access;
    private final ObjectProvider<RedissonClient> redis;
    private final CachePolicyWebMapper mapper;
    private final ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition<?>> definitions;
    public CachePolicyController(ObjectProvider<CachePolicyManagementService> services, ObjectProvider<CachePolicyRefreshService> refreshers,
            ObjectProvider<CacheSceneRegistry> scenes, ObjectProvider<CachePolicyMetadataAccessPolicy> access, ObjectProvider<RedissonClient> redis, CachePolicyWebMapper mapper,
            ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition<?>> definitions) {
        this.services = services; this.refreshers = refreshers; this.scenes = scenes; this.access = access; this.redis = redis; this.mapper = mapper; this.definitions = definitions;
    }
    public record SceneView(String code, String displayName, String resourceType, boolean exactReadOnlyContent, Set<CacheMode> allowedModes, int maximumTtlSeconds, int maximumEntries,
                            long maximumWeightBytes, int maximumEntryBytes, boolean allowNegative, boolean redisAvailable,
                            CachePolicyWebMapper.PolicyValues defaultPolicy) { }
    public record SaveView(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope, String sceneCode, Long policyId, long policyVersion, long savedRevision,
                           Long metadataRevisionId, long appliedRevision, String configurationStatus, String failureCode) { }
    public record PublicationView(String sceneCode, long versionNo, Long draftRevisionId, Long publishedRevisionId) { }
    @GetMapping("/scenes")
    @RequirePermission(permissionCode = "cache:policy:read", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<List<SceneView>> scenes() {
        var context = SecurityContextHolder.requireContext(); required(access).requireRead(context, CachePolicyScope.app(context.appId()).identity("catalog"));
        var descriptions = definitions.stream().collect(java.util.stream.Collectors.toMap(
                definition -> definition.scene().code(), java.util.function.Function.identity()));
        return WebResponse.success(required(scenes).scenes().stream().map(scene -> {
            var definition = descriptions.get(scene.code());
            String displayName = definition != null ? definition.displayName()
                    : scene.code().equals("metadata-version-content") ? "元数据历史正文" : scene.code();
            return new SceneView(scene.code(), displayName, definition == null ? null : definition.resourceType(),
                    scene.exactReadOnlyContent(), scene.allowedModes(), Math.toIntExact(scene.maximumTtl().toSeconds()),
                    scene.maximumEntries(), scene.maximumWeightBytes(), scene.maximumEntryBytes(), scene.allowNegative(),
                    redis.getIfAvailable() != null, mapper.values(scene.defaultPolicy()));
        }).toList());
    }
    @GetMapping("/policies")
    @RequirePermission(permissionCode = "cache:policy:read", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<List<CachePolicyWebMapper.PolicyView>> list(@io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope) {
        var context = SecurityContextHolder.requireContext();
        var policies = required(services).list(context, scope);
        var publicationIndex = required(services).publications(context, scope).stream().collect(java.util.stream.Collectors.toMap(
                io.saasforge.cache.core.CachePolicyPublication::sceneCode, java.util.function.Function.identity()));
        return WebResponse.success(policies.stream().map(row -> mapper.view(row, publicationIndex.get(row.sceneCode()))).toList());
    }
    @GetMapping("/policy-publications")
    @RequirePermission(permissionCode = "cache:policy:read", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<List<PublicationView>> publications(@io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope) {
        return WebResponse.success(required(services).publications(SecurityContextHolder.requireContext(), scope).stream()
                .map(head -> new PublicationView(head.sceneCode(), head.versionNo(), head.draftRevisionId(), head.publishedRevisionId())).toList());
    }
    @PutMapping("/policies/{sceneCode}")
    @RequirePermission(permissionCode = "cache:policy:write", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<SaveView> save(@PathVariable String sceneCode, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope, @RequestBody JsonNode body) {
        return WebResponse.success(draftResult(required(services).save(SecurityContextHolder.requireContext(), mapper.mutation(scope, sceneCode, body))));
    }
    @DeleteMapping("/policies/{sceneCode}")
    @RequirePermission(permissionCode = "cache:policy:write", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<SaveView> remove(@PathVariable String sceneCode, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope, @RequestParam long expectedVersion) {
        if (scope != MetadataScope.APP) throw new IllegalArgumentException("Only APP overrides can be removed; set GLOBAL mode OFF to disable");
        return WebResponse.success(draftResult(required(services).removeOverride(SecurityContextHolder.requireContext(), sceneCode, expectedVersion)));
    }
    @PostMapping("/policies/{sceneCode}/restore")
    @RequirePermission(permissionCode = "cache:policy:restore", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<SaveView> restore(@PathVariable String sceneCode, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope, @RequestBody JsonNode body) {
        var command = mapper.restore(body);
        return WebResponse.success(draftResult(required(services).restore(SecurityContextHolder.requireContext(), scope, sceneCode, command.metadataRevisionId(), command.expectedVersion())));
    }
    @PostMapping("/policies/{sceneCode}/publish")
    @RequirePermission(permissionCode = "cache:policy:write", resourceCode = "cache:policy", scope = DataScopeType.ALL)
    public WebResponse<SaveView> publish(@PathVariable String sceneCode, @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})) @RequestParam("metadataScope") MetadataScope scope, @RequestBody JsonNode body) {
        var command = mapper.publish(body);
        return WebResponse.success(result(required(services).publish(SecurityContextHolder.requireContext(), scope, sceneCode,
                command.metadataRevisionId(), command.expectedContentRevision())));
    }
    private SaveView draftResult(CachePolicySaveResult saved) {
        return new SaveView(saved.scope().scope(), saved.sceneCode(), saved.policyId(), saved.policyVersion(), saved.savedRevision(),
                saved.metadataRevisionId(), 0L, "DRAFT", null);
    }
    private SaveView result(CachePolicySaveResult saved) {
        try {
            // afterCommit already requests an asynchronous refresh; never wait for its loading monitor here.
            var refresh = required(refreshers).currentResult();
            long applied = refresh.appliedRevisions().getOrDefault(saved.scope(), 0L);
            return new SaveView(saved.scope().scope(), saved.sceneCode(), saved.policyId(), saved.policyVersion(), saved.savedRevision(), saved.metadataRevisionId(), applied,
                    refresh.successful() && applied >= saved.savedRevision() ? "APPLIED_LOCALLY" : "PENDING", refresh.failureCode());
        } catch (RuntimeException unavailable) {
            // Persistence has already committed. A refresh failure cannot revoke that outcome.
            return new SaveView(saved.scope().scope(), saved.sceneCode(), saved.policyId(), saved.policyVersion(), saved.savedRevision(),
                    saved.metadataRevisionId(), 0L, "PENDING", "REFRESH_FAILED");
        }
    }

    private static <T> T required(ObjectProvider<T> provider) { return FeatureAvailability.require(provider, "CACHE_FEATURE_UNAVAILABLE", "Cache feature is not configured"); }
}
