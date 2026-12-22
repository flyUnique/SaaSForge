package io.saasforge.app.agent.web;


import io.saasforge.agent.application.catalog.AgentCapabilityCatalogQueryService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-capabilities")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentCapabilityController implements io.saasforge.app.web.support.MetadataScopeQueryContract {

    private static final String RESOURCE_CODE = "agent:capability";

    private final ObjectProvider<AgentCapabilityCatalogQueryService> serviceProvider;
    private final AgentDefinitionWebMapper mapper;

    public AgentCapabilityController(ObjectProvider<AgentCapabilityCatalogQueryService> serviceProvider) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentDefinitionWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:capability:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentDefinitionResponses.CapabilityPageResponse> list(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam("metadataScope") io.saasforge.metadata.MetadataScope scope,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long afterCapabilityVersionId
    ) {
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(mapper.capabilityPage(service().listAvailable(
                context,
                scope,
                pageSize,
                afterCapabilityVersionId == null ? 0L : afterCapabilityVersionId
        )));
    }

    private AgentCapabilityCatalogQueryService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_MANAGEMENT_UNAVAILABLE",
                "agent management feature is not configured"
        );
    }
}
