package io.saasforge.app.agent.web;

import io.saasforge.agent.application.catalog.AgentModelProfileCatalogQueryService;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-model-profiles")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentModelProfileController {

    private static final String RESOURCE_CODE = "agent:capability";

    private final ObjectProvider<AgentModelProfileCatalogQueryService> serviceProvider;
    private final AgentDefinitionWebMapper mapper;

    public AgentModelProfileController(ObjectProvider<AgentModelProfileCatalogQueryService> serviceProvider) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentDefinitionWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:capability:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<AgentDefinitionResponses.ModelProfileResponse>> list(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "") String search) {
        PageRequest page = PageRequest.of(pageNo, pageSize);
        var available = service().listAvailable(SecurityContextHolder.requireContext(), search).stream()
                .map(mapper::modelProfile)
                .toList();
        int start = (int) Math.min(page.offset(), available.size());
        int end = Math.min(start + page.pageSize(), available.size());
        return WebResponse.success(PageResult.of(available.subList(start, end), available.size(), page));
    }

    private AgentModelProfileCatalogQueryService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_MANAGEMENT_UNAVAILABLE",
                "agent management feature is not configured"
        );
    }
}
