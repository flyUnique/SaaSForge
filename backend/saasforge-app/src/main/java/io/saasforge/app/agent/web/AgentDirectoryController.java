package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentDirectoryService;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.Command;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryImpact;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryPage;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryReceipt;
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

public abstract class AgentDirectoryController implements MetadataScopeQueryContract {
    private final AgentDirectoryService service;
    private final Kind kind;

    protected AgentDirectoryController(AgentDirectoryService service, Kind kind) {
        this.service = service;
        this.kind = kind;
    }

    @GetMapping
    public ResponseEntity<WebResponse<DirectoryPage>> list(
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) Long afterId,
            @RequestParam(required = false) String keyword) {
        return response(service.list(SecurityContextHolder.requireContext(), kind, metadataScope, afterId, pageSize, keyword));
    }

    @GetMapping("/{resourceId}/impact")
    public ResponseEntity<WebResponse<DirectoryImpact>> impact(@PathVariable Long resourceId,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope) {
        return response(service.impact(SecurityContextHolder.requireContext(), kind, metadataScope, resourceId));
    }

    @GetMapping("/operations/{idempotencyKey}")
    public ResponseEntity<WebResponse<DirectoryReceipt>> operation(@PathVariable String idempotencyKey,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope) {
        return response(service.operation(SecurityContextHolder.requireContext(), kind, metadataScope, idempotencyKey));
    }

    @Schema(requiredProperties = {"metadataScope", "expectedVersionNo", "reason", "idempotencyKey"})
    public record DirectoryActionRequest(
            @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) JsonNode metadataScope,
            @Schema(implementation = String.class, pattern = "^[0-9]+$") JsonNode expectedVersionNo,
            @Schema(implementation = String.class, minLength = 1, maxLength = 1000) JsonNode reason,
            @Schema(implementation = String.class, pattern = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$") JsonNode idempotencyKey
    ) implements MetadataScopeBodyContract {
        Command command() {
            for (var value : new JsonNode[]{metadataScope, expectedVersionNo, reason, idempotencyKey}) {
                if (value == null || !value.isTextual()) throw new IllegalArgumentException("Expected string fields");
            }
            if (!expectedVersionNo.asString().matches("[0-9]+")) throw new IllegalArgumentException("Invalid version");
            return new Command(MetadataScope.valueOf(metadataScope.asString()), Long.parseLong(expectedVersionNo.asString()),
                    reason.asString(), idempotencyKey.asString());
        }
    }

    protected ResponseEntity<WebResponse<DirectoryReceipt>> apply(Long id, Action action, DirectoryActionRequest request) {
        return response(service.apply(SecurityContextHolder.requireContext(), kind, id, action, request.command()));
    }

    private static <T> ResponseEntity<WebResponse<T>> response(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(result));
    }

    @RestController
    @RequestMapping("/api/v1/agent-directories/definitions")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public static class AgentDefinitionDirectoryController extends AgentDirectoryController {
        public AgentDefinitionDirectoryController(AgentDirectoryService service) {
            super(service, Kind.DEFINITION);
        }

        @PostMapping("/{resourceId}/enable")
        @RequirePermission(permissionCode = "agent:definition:enable", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> enable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.ENABLE, request);
        }

        @PostMapping("/{resourceId}/disable")
        @RequirePermission(permissionCode = "agent:definition:disable", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> disable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.DISABLE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-directories/aliases")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public static class AgentAliasDirectoryController extends AgentDirectoryController {
        public AgentAliasDirectoryController(AgentDirectoryService service) {
            super(service, Kind.ALIAS);
        }

        @PostMapping("/{resourceId}/enable")
        @RequirePermission(permissionCode = "agent:definition:enable", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> enable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.ENABLE, request);
        }

        @PostMapping("/{resourceId}/disable")
        @RequirePermission(permissionCode = "agent:definition:disable", resourceCode = "agent:definition", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> disable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.DISABLE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-directories/skills")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:skill:read", resourceCode = "agent:skill", scope = DataScopeType.ALL)
    public static class AgentSkillDirectoryController extends AgentDirectoryController {
        public AgentSkillDirectoryController(AgentDirectoryService service) {
            super(service, Kind.SKILL);
        }

        @PostMapping("/{resourceId}/enable")
        @RequirePermission(permissionCode = "agent:skill:enable", resourceCode = "agent:skill", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> enable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.ENABLE, request);
        }

        @PostMapping("/{resourceId}/disable")
        @RequirePermission(permissionCode = "agent:skill:disable", resourceCode = "agent:skill", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> disable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.DISABLE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-directories/capabilities")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:capability:read", resourceCode = "agent:capability", scope = DataScopeType.ALL)
    public static class AgentCapabilityDirectoryController extends AgentDirectoryController {
        public AgentCapabilityDirectoryController(AgentDirectoryService service) {
            super(service, Kind.CAPABILITY);
        }

        @PostMapping("/{resourceId}/enable")
        @RequirePermission(permissionCode = "agent:capability:enable", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> enable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.ENABLE, request);
        }

        @PostMapping("/{resourceId}/disable")
        @RequirePermission(permissionCode = "agent:capability:disable", resourceCode = "agent:capability", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> disable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.DISABLE, request);
        }
    }

    @RestController
    @RequestMapping("/api/v1/agent-directories/mcp")
    @RequirePrincipal(PrincipalType.SYS_USER)
    @AgentAdminTenantOnly
    @AllowAuthenticationMethods(AuthenticationMethod.BEARER)
    @RequirePermission(permissionCode = "agent:mcp:read", resourceCode = "agent:mcp", scope = DataScopeType.ALL)
    public static class AgentMcpDirectoryController extends AgentDirectoryController {
        public AgentMcpDirectoryController(AgentDirectoryService service) {
            super(service, Kind.MCP);
        }

        @PostMapping("/{resourceId}/enable")
        @RequirePermission(permissionCode = "agent:mcp:enable", resourceCode = "agent:mcp", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> enable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.ENABLE, request);
        }

        @PostMapping("/{resourceId}/disable")
        @RequirePermission(permissionCode = "agent:mcp:disable", resourceCode = "agent:mcp", scope = DataScopeType.ALL)
        public ResponseEntity<WebResponse<DirectoryReceipt>> disable(
                @PathVariable Long resourceId, @RequestBody DirectoryActionRequest request) {
            return apply(resourceId, Action.DISABLE, request);
        }
    }
}
