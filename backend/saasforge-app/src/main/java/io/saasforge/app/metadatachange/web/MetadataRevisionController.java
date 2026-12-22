package io.saasforge.app.metadatachange.web;

import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.metadatachange.core.MetadataComparison;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.time.Instant;

/** Per-resource permissions are deliberately checked by the registered provider on every reader call. */
@RestController
@RequestMapping("/api/v1/metadata-changes/{resourceType}/{resourceKey}/versions")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class MetadataRevisionController implements io.saasforge.app.web.support.MetadataScopeQueryContract {
    private final ObjectProvider<MetadataRevisionReader> readers;
    private final ObjectProvider<MetadataResourceRegistry> registries;
    public MetadataRevisionController(ObjectProvider<MetadataRevisionReader> readers, ObjectProvider<MetadataResourceRegistry> registries) { this.readers = readers; this.registries = registries; }
    @GetMapping
    public WebResponse<PageResult<MetadataRevisionView>> list(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") MetadataScope scope,
            @RequestParam(required = false) Integer pageNo, @RequestParam(required = false) Integer pageSize) {
        var pagination = PageRequest.of(pageNo, pageSize);
        var identity = identity(scope, resourceType, resourceKey);
        var reader = required(readers);
        var page = reader.list(SecurityContextHolder.requireContext(), identity, pagination.pageNo(), pagination.pageSize());
        return WebResponse.success(PageResult.of(page.items().stream()
                .map(revision -> view(revision, page.currentRevisionId())).toList(), page.total(), pagination));
    }
    @GetMapping("/runtime-support")
    public WebResponse<io.saasforge.metadatachange.core.MetadataRuntimeSupport> runtimeSupport(@PathVariable String resourceType,@PathVariable String resourceKey,@RequestParam("metadataScope") MetadataScope scope) {
        var identity=identity(scope,resourceType,resourceKey);var registry=required(registries);var provider=registry.nativeProvider(resourceType);
        if(provider.isPresent()) provider.get().requireRead(SecurityContextHolder.requireContext(),identity);
        else registry.policy(resourceType).requireRead(SecurityContextHolder.requireContext(),identity);
        var support=registry.runtimeSupport(resourceType);
        if(!support.scopes().contains(scope)) throw new IllegalArgumentException("METADATA_RUNTIME_SCOPE_UNSUPPORTED");
        return WebResponse.success(support);
    }
    @GetMapping("/{revisionId}")
    public WebResponse<MetadataRevisionView> get(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") MetadataScope scope, @PathVariable Long revisionId) {
        var identity = identity(scope, resourceType, resourceKey);
        var reader = required(readers);
        var detail = reader.getDetail(SecurityContextHolder.requireContext(), identity, revisionId);
        return WebResponse.success(view(detail.revision(), detail.currentRevisionId()));
    }
    @GetMapping("/compare")
    public WebResponse<MetadataComparison> compare(@PathVariable String resourceType, @PathVariable String resourceKey, @RequestParam("metadataScope") MetadataScope scope, @RequestParam Long leftId, @RequestParam Long rightId) {
        return WebResponse.success(required(readers).compare(SecurityContextHolder.requireContext(), identity(scope, resourceType, resourceKey), leftId, rightId));
    }
    private MetadataIdentity identity(MetadataScope scope, String type, String key) {
        var context = SecurityContextHolder.requireContext();
        return switch (scope) {
            case APP -> new MetadataIdentity(scope, context.appId(), type, key);
            case TENANT -> new MetadataIdentity(scope, context.appId(), context.tenantId(), type, key);
            case GLOBAL -> new MetadataIdentity(scope, null, type, key);
        };
    }
    private MetadataRevisionView view(MetadataRevision r, Long currentId) {
        boolean current = r.id().equals(currentId);
        var registry = required(registries);
        boolean canRestore = !current && r.snapshot() != null && registry.nativeProvider(r.identity().resourceType())
                .map(provider -> provider.canRestore(r))
                .orElseGet(() -> registry.schema(r.identity().resourceType()).canRestore(r.snapshot().schemaVersion()));
        return MetadataRevisionViews.of(r, currentId, canRestore);
    }
    private static <T> T required(ObjectProvider<T> provider) { return FeatureAvailability.require(provider, "METADATA_CHANGE_FEATURE_UNAVAILABLE", "Metadata change feature is not configured"); }
}
