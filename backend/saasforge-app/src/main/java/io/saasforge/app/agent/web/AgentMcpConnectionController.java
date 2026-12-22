package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.mcp.AgentMcpConnectionService;
import io.saasforge.agent.application.mcp.AgentMcpDiscoveryService;
import io.saasforge.agent.application.mcp.AgentMcpToolPublicationService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.saasforge.security.SecurityContext;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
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
@RequestMapping("/api/v1/agent-mcp-connections")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentMcpConnectionController {

    private static final String RESOURCE_CODE = "agent:mcp";

    private final ObjectProvider<AgentMcpConnectionService> serviceProvider;
    private final AgentMcpConnectionWebMapper mapper;
    private final ObjectProvider<AgentMcpDiscoveryService> discoveryProvider;
    private final ObjectProvider<AgentMcpToolPublicationService> publicationProvider;

    public AgentMcpConnectionController(ObjectProvider<AgentMcpConnectionService> serviceProvider,
            ObjectProvider<AgentMcpDiscoveryService> discoveryProvider,
            ObjectProvider<AgentMcpToolPublicationService> publicationProvider) {
        this.discoveryProvider = discoveryProvider;
        this.publicationProvider = publicationProvider;
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentMcpConnectionWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:mcp:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.ConnectionPageResponse> list(
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long afterConnectionId
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(mapper.connectionPage(service().list(
                context,
                pageSize,
                afterConnectionId == null ? 0L : afterConnectionId
        )));
    }

    @GetMapping("/{connectionId}")
    @RequirePermission(permissionCode = "agent:mcp:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.ConnectionResponse> get(@PathVariable Long connectionId) {
        return WebResponse.success(mapper.connection(service().get(
                SecurityContextHolder.requireContext(),
                connectionId
        )));
    }

    @PostMapping
    @RequirePermission(permissionCode = "agent:mcp:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.ConnectionResponse> create(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentMcpConnectionRequests.CreateConnection.class)))
            @RequestBody JsonNode body) {
        return WebResponse.success(mapper.connection(service().create(
                SecurityContextHolder.requireContext(),
                mapper.toCreateConnection(body)
        )));
    }

    @PutMapping("/{connectionId}")
    @RequirePermission(permissionCode = "agent:mcp:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.ConnectionResponse> update(
            @PathVariable Long connectionId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentMcpConnectionRequests.UpdateConnection.class)))
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.connection(service().update(
                SecurityContextHolder.requireContext(),
                mapper.toUpdateConnection(connectionId, body)
        )));
    }

    @PostMapping("/{connectionId}/discover")
    @RequirePermission(permissionCode = "agent:mcp:discover", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.DiscoverySnapshotResponse> discover(@PathVariable Long connectionId) {
        var discovery = FeatureAvailability.require(discoveryProvider, "MCP_DISCOVERY_UNAVAILABLE", "MCP discovery unavailable");
        return WebResponse.success(mapper.snapshot(AgentMcpConnectionService.snapshotView(
                discovery.discover(SecurityContextHolder.requireContext(), connectionId))));
    }

    @PostMapping("/{connectionId}/stage-tool")
    @RequirePermission(permissionCode = "agent:mcp:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentMcpConnectionResponses.ToolStageResponse> stageTool(
            @PathVariable Long connectionId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentMcpConnectionRequests.StageTool.class)))
            @RequestBody JsonNode body) {
        var publisher = FeatureAvailability.require(publicationProvider, "MCP_PUBLICATION_UNAVAILABLE", "MCP publication unavailable");
        var version = publisher.stage(SecurityContextHolder.requireContext(), mapper.toStageTool(connectionId, body));
        return WebResponse.success(new AgentMcpConnectionResponses.ToolStageResponse(version.id(),
                version.capabilityId(), version.ref().capabilityCode(), version.ref().capabilityVersion(),
                version.status().name(), version.contentHash()));
    }


    private AgentMcpConnectionService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_MCP_MANAGEMENT_UNAVAILABLE",
                "agent MCP management feature is not configured"
        );
    }
}
