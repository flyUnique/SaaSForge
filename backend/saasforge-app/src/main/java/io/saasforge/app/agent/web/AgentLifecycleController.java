package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentLifecycleService;
import io.saasforge.agent.core.directory.AgentLifecycle.Action;
import io.saasforge.agent.core.directory.AgentLifecycle.Command;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleImpact;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleReceipt;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersions;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.MetadataScopeBodyContract;
import io.saasforge.app.web.support.MetadataScopeQueryContract;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

public abstract class AgentLifecycleController implements MetadataScopeQueryContract {
    private final AgentLifecycleService service;
    private final Kind kind;

    protected AgentLifecycleController(AgentLifecycleService service, Kind kind) {
        this.service = service;
        this.kind = kind;
    }

    @GetMapping("/{resourceId}/impact")
    public ResponseEntity<WebResponse<LifecycleImpact>> impact(@PathVariable Long resourceId,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope, @RequestParam Action action,
            @RequestParam(required = false) Long versionId, @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return response(service.impact(SecurityContextHolder.requireContext(), kind, metadataScope, resourceId,
                versionId, action, pageNo, pageSize));
    }

    @GetMapping("/operations/{idempotencyKey}")
    public ResponseEntity<WebResponse<LifecycleReceipt>> operation(@PathVariable String idempotencyKey,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope) {
        var result = service.operation(SecurityContextHolder.requireContext(), kind, metadataScope, idempotencyKey);
        return response(result);
    }

    @Schema(requiredProperties = {"metadataScope", "expectedVersionNo", "reason", "idempotencyKey"})
    public record LifecycleRequest(
            @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) JsonNode metadataScope,
            @Schema(implementation = String.class, pattern = "^[1-9][0-9]*$") JsonNode versionId,
            @Schema(implementation = String.class, pattern = "^[0-9]+$") JsonNode expectedVersionNo,
            @Schema(implementation = String.class, minLength = 1, maxLength = 1000) JsonNode reason,
            @Schema(implementation = String.class, pattern = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$") JsonNode idempotencyKey
    ) implements MetadataScopeBodyContract {
        Command command() {
            var common = new AgentDirectoryController.DirectoryActionRequest(
                    metadataScope, expectedVersionNo, reason, idempotencyKey).command();
            if (versionId != null && !versionId.isNull()
                    && (!versionId.isTextual() || !versionId.asString().matches("[1-9][0-9]*"))) {
                throw new IllegalArgumentException("Expected a positive string version ID");
            }
            Long version = versionId == null || versionId.isNull() ? null : Long.valueOf(versionId.asString());
            return new Command(common.metadataScope(), version, common.expectedVersionNo(), common.reason(), common.idempotencyKey());
        }
    }

    protected ResponseEntity<WebResponse<LifecycleReceipt>> apply(Long id, Action action, LifecycleRequest request) {
        var result = service.apply(SecurityContextHolder.requireContext(), kind, id, action, request.command());
        return response(result);
    }

    protected ResponseEntity<WebResponse<LifecycleVersions>> list(Long id, MetadataScope scope, Long afterId, int size) {
        return response(service.versions(SecurityContextHolder.requireContext(), kind, scope, id, afterId, size));
    }

    private static <T> ResponseEntity<WebResponse<T>> response(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(result));
    }

    @RestController
    @RequestMapping("/api/v1/agent-lifecycle/definitions")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public static class AgentDefinitionLifecycleController extends AgentLifecycleController {
        public AgentDefinitionLifecycleController(AgentLifecycleService service) {
            super(service, Kind.DEFINITION);
        }

        @GetMapping("/{resourceId}/versions")
        public ResponseEntity<WebResponse<LifecycleVersions>> versions(@PathVariable Long resourceId,
                @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
                @RequestParam MetadataScope metadataScope, @RequestParam(required = false) Long afterId,
                @RequestParam(defaultValue = "20") int pageSize) {
            return list(resourceId, metadataScope, afterId, pageSize);
        }

        @PostMapping("/{resourceId}/retire")
        @RequirePermission(permissionCode = "agent:definition:publish", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> retire(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.RETIRE, request);
        }

        @PostMapping("/{resourceId}/security-retire")
        @RequirePermission(permissionCode = "agent:definition:security-retire", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> securityRetire(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.SECURITY_RETIRE, request);
        }

        @PostMapping("/{resourceId}/abandon")
        @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> abandon(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.ABANDON, request);
        }

        @PostMapping("/{resourceId}/delete")
        @RequirePermission(permissionCode = "agent:definition:delete", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> delete(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.DELETE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-lifecycle/capabilities")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:capability:read", resourceCode = "agent:capability", scope = DataScopeType.ALL)
    public static class AgentCapabilityLifecycleController extends AgentLifecycleController {
        public AgentCapabilityLifecycleController(AgentLifecycleService service) {
            super(service, Kind.CAPABILITY);
        }

        @GetMapping("/{resourceId}/versions")
        public ResponseEntity<WebResponse<LifecycleVersions>> versions(@PathVariable Long resourceId,
                @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
                @RequestParam MetadataScope metadataScope, @RequestParam(required = false) Long afterId,
                @RequestParam(defaultValue = "20") int pageSize) {
            return list(resourceId, metadataScope, afterId, pageSize);
        }

        @PostMapping("/{resourceId}/retire")
        @RequirePermission(permissionCode = "agent:capability:publish", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> retire(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.RETIRE, request);
        }

        @PostMapping("/{resourceId}/security-retire")
        @RequirePermission(permissionCode = "agent:capability:security-retire", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> securityRetire(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.SECURITY_RETIRE, request);
        }

        @PostMapping("/{resourceId}/abandon")
        @RequirePermission(permissionCode = "agent:capability:manage", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> abandon(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.ABANDON, request);
        }

        @PostMapping("/{resourceId}/delete")
        @RequirePermission(permissionCode = "agent:capability:delete", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> delete(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.DELETE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-lifecycle/aliases")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public static class AgentAliasLifecycleController extends AgentLifecycleController {
        public AgentAliasLifecycleController(AgentLifecycleService service) {
            super(service, Kind.ALIAS);
        }

        @PostMapping("/{resourceId}/unbind")
        @RequirePermission(permissionCode = "agent:definition:unbind", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> unbind(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.UNBIND, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-lifecycle/mcp")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:mcp:read", resourceCode = "agent:mcp", scope = DataScopeType.ALL)
    public static class AgentMcpLifecycleController extends AgentLifecycleController {
        public AgentMcpLifecycleController(AgentLifecycleService service) {
            super(service, Kind.MCP);
        }

        @PostMapping("/{resourceId}/delete")
        @RequirePermission(permissionCode = "agent:mcp:delete", resourceCode = "agent:mcp", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<LifecycleReceipt>> delete(
                @PathVariable Long resourceId, @RequestBody LifecycleRequest request) {
            return apply(resourceId, Action.DELETE, request);
        }
    }
}
