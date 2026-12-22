package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.core.policy.AgentPolicyScope;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

@RestController
@RequestMapping("/api/v1/agent-policies")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentPolicyController {

    private static final String RESOURCE_CODE = "agent:policy";

    private final ObjectProvider<AgentPolicyManagementService> serviceProvider;
    private final AgentGovernanceWebMapper mapper;

    public AgentPolicyController(ObjectProvider<AgentPolicyManagementService> serviceProvider) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentGovernanceWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:policy:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyPageResponse> list(
            @RequestParam(required = false) Set<AgentPolicyScope> scope,
            @RequestParam(required = false) String afterPolicyId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return WebResponse.success(mapper.policyPage(service().find(
                SecurityContextHolder.requireContext(),
                mapper.toPolicies(scope, afterPolicyId, limit)
        )));
    }

    @GetMapping("/platform")
    @RequirePermission(permissionCode = "agent:policy:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> platform() {
        return WebResponse.success(mapper.policy(service().platformPolicy(SecurityContextHolder.requireContext())));
    }

    @GetMapping("/{scope}")
    @RequirePermission(permissionCode = "agent:policy:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> get(
            @PathVariable AgentPolicyScope scope
    ) {
        return WebResponse.success(mapper.policy(service().get(
                SecurityContextHolder.requireContext(),
                mapper.toPolicyTarget(scope, null)
        )));
    }

    @GetMapping("/{scope}/{scopeRef}")
    @RequirePermission(permissionCode = "agent:policy:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> getWithRef(
            @PathVariable AgentPolicyScope scope,
            @PathVariable Long scopeRef
    ) {
        return WebResponse.success(mapper.policy(service().get(
                SecurityContextHolder.requireContext(),
                mapper.toPolicyTarget(scope, scopeRef)
        )));
    }

    @PutMapping("/platform")
    @RequirePermission(permissionCode = "agent:policy:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> putPlatform(@RequestBody JsonNode body) {
        throw new IllegalArgumentException("PLATFORM policy projection is read only");
    }

    @PutMapping("/{scope}")
    @RequirePermission(permissionCode = "agent:policy:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> put(
            @PathVariable AgentPolicyScope scope,
            @RequestBody JsonNode body
    ) {
        if (scope == AgentPolicyScope.AGENT_RELEASE || scope == AgentPolicyScope.CAPABILITY) {
            throw new IllegalArgumentException("scopeRef is required for " + scope);
        }
        return WebResponse.success(mapper.policy(service().put(
                SecurityContextHolder.requireContext(),
                mapper.toPutPolicy(scope, null, body)
        )));
    }

    @PutMapping("/{scope}/{scopeRef}")
    @RequirePermission(permissionCode = "agent:policy:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.PolicyResponse> putWithRef(
            @PathVariable AgentPolicyScope scope,
            @PathVariable Long scopeRef,
            @RequestBody JsonNode body
    ) {
        if (scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT) {
            throw new IllegalArgumentException("scopeRef must be absent for " + scope);
        }
        return WebResponse.success(mapper.policy(service().put(
                SecurityContextHolder.requireContext(),
                mapper.toPutPolicy(scope, scopeRef, body)
        )));
    }

    private AgentPolicyManagementService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_POLICY_UNAVAILABLE",
                "agent policy feature is not configured"
        );
    }
}
