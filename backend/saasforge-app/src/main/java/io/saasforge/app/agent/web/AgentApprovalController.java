package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.approval.AgentApprovalService;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-approvals")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentApprovalController {

    private static final String RESOURCE_CODE = "agent:approval";

    private final ObjectProvider<AgentApprovalQueryService> queryServiceProvider;
    private final ObjectProvider<AgentApprovalService> approvalServiceProvider;
    private final AgentGovernanceWebMapper mapper;

    public AgentApprovalController(
            ObjectProvider<AgentApprovalQueryService> queryServiceProvider,
            ObjectProvider<AgentApprovalService> approvalServiceProvider
    ) {
        this.queryServiceProvider = queryServiceProvider;
        this.approvalServiceProvider = approvalServiceProvider;
        this.mapper = new AgentGovernanceWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:approval:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.ApprovalPageResponse> list(
            @RequestParam(required = false) String afterApprovalId,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return WebResponse.success(mapper.approvalPage(queryService().find(
                SecurityContextHolder.requireContext(),
                mapper.toApprovals(afterApprovalId, limit)
        )));
    }

    @GetMapping("/{approvalId}")
    @RequirePermission(permissionCode = "agent:approval:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.ApprovalDetailResponse> get(@PathVariable Long approvalId) {
        return WebResponse.success(mapper.approvalDetail(queryService().get(
                SecurityContextHolder.requireContext(),
                approvalId
        )));
    }

    @PostMapping("/{approvalId}/approve")
    @RequirePermission(permissionCode = "agent:approval:decide", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.ApprovalDecisionResultResponse> approve(
            @PathVariable Long approvalId,
            @RequestBody JsonNode body
    ) {
        return decide(approvalId, AgentApprovalDecisionValue.APPROVE, body);
    }

    @PostMapping("/{approvalId}/reject")
    @RequirePermission(permissionCode = "agent:approval:decide", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentGovernanceResponses.ApprovalDecisionResultResponse> reject(
            @PathVariable Long approvalId,
            @RequestBody JsonNode body
    ) {
        return decide(approvalId, AgentApprovalDecisionValue.REJECT, body);
    }

    private WebResponse<AgentGovernanceResponses.ApprovalDecisionResultResponse> decide(
            Long approvalId,
            AgentApprovalDecisionValue decision,
            JsonNode body
    ) {
        return WebResponse.success(mapper.approvalDecision(approvalService().decide(
                SecurityContextHolder.requireContext(),
                mapper.toDecision(approvalId, decision, body)
        )));
    }

    private AgentApprovalQueryService queryService() {
        return FeatureAvailability.require(
                queryServiceProvider,
                "AGENT_APPROVAL_QUERY_UNAVAILABLE",
                "agent approval query feature is not configured"
        );
    }

    private AgentApprovalService approvalService() {
        return FeatureAvailability.require(
                approvalServiceProvider,
                "AGENT_APPROVAL_DECISION_UNAVAILABLE",
                "agent approval decision feature is not configured"
        );
    }
}
