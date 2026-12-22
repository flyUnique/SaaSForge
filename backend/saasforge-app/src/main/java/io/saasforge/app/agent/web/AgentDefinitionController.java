package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.definition.AgentDefinitionService;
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
@RequestMapping("/api/v1/agents")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentDefinitionController {

    private static final String RESOURCE_CODE = "agent:definition";

    private final ObjectProvider<AgentDefinitionService> serviceProvider;
    private final AgentDefinitionWebMapper mapper;

    public AgentDefinitionController(
            ObjectProvider<AgentDefinitionService> serviceProvider,
            ObjectProvider<io.saasforge.app.agent.studio.AgentPreviewService> previews
    ) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentDefinitionWebMapper(
                true,
                previews.getIfAvailable() != null
        );
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.DefinitionPageResponse> list(
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long afterDefinitionId
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(mapper.definitionPage(service().list(
                context,
                pageSize,
                afterDefinitionId == null ? 0L : afterDefinitionId
        )));
    }

    @GetMapping("/{definitionId}")
    @RequirePermission(permissionCode = "agent:definition:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.DefinitionDetailResponse> get(@PathVariable Long definitionId) {
        return WebResponse.success(mapper.definitionDetail(service().get(
                SecurityContextHolder.requireContext(),
                definitionId
        )));
    }

    @PostMapping
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.DefinitionDetailResponse> create(@RequestBody JsonNode body) {
        return WebResponse.success(mapper.definitionDetail(service().create(
                SecurityContextHolder.requireContext(),
                mapper.toCreateDefinition(body)
        )));
    }

    @PostMapping("/{definitionId}/releases")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.ReleaseDetailResponse> createRelease(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.releaseDetail(service().createRelease(
                SecurityContextHolder.requireContext(),
                mapper.toCreateRelease(definitionId, body)
        )));
    }

    @PostMapping("/{definitionId}/releases/{releaseId}/publish")
    @RequirePermission(permissionCode = "agent:definition:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.ReleaseDetailResponse> publish(
            @PathVariable Long definitionId,
            @PathVariable Long releaseId,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.releaseDetail(service().publish(
                SecurityContextHolder.requireContext(),
                mapper.toPublishRelease(definitionId, releaseId, body)
        )));
    }

    @PutMapping("/{definitionId}/aliases/{aliasCode}")
    @RequirePermission(permissionCode = "agent:definition:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.AliasResponse> putAlias(
            @PathVariable Long definitionId,
            @PathVariable String aliasCode,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.alias(service().putAlias(
                SecurityContextHolder.requireContext(),
                mapper.toPutAlias(definitionId, aliasCode, body)
        )));
    }

    private AgentDefinitionService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_MANAGEMENT_UNAVAILABLE",
                "agent management feature is not configured"
        );
    }
}
