package io.saasforge.app.agent.web;

import io.saasforge.agent.application.query.AgentUsageQueryService;
import io.saasforge.app.web.feature.FeatureAvailability;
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
@RequestMapping("/api/v1/agent-usage")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentUsageController {

    private static final String RESOURCE_CODE = "agent:usage";

    private final ObjectProvider<AgentUsageQueryService> serviceProvider;
    private final AgentGovernanceWebMapper mapper;

    public AgentUsageController(ObjectProvider<AgentUsageQueryService> serviceProvider) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentGovernanceWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:usage:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.UsageSummaryResponse> summarize(
            @RequestParam(required = false) String occurredFromInclusive,
            @RequestParam(required = false) String occurredToExclusive,
            @RequestParam(required = false) String definitionId,
            @RequestParam(required = false) String capabilityCode,
            @RequestParam(required = false) String capabilityVersion,
            @RequestParam(defaultValue = "100") int limit
    ) {
        return WebResponse.success(mapper.usageSummary(service().summarize(
                SecurityContextHolder.requireContext(),
                mapper.toUsage(
                        occurredFromInclusive,
                        occurredToExclusive,
                        definitionId,
                        capabilityCode,
                        capabilityVersion,
                        limit
                )
        )));
    }

    private AgentUsageQueryService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_USAGE_UNAVAILABLE",
                "agent usage feature is not configured"
        );
    }
}
