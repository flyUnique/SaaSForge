package io.saasforge.app.agent.web;

import io.saasforge.agent.application.approval.AgentApprovalPreviewService;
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
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-approvals")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentApprovalPreviewController {
    private final ObjectProvider<AgentApprovalPreviewService> services;
    private final AgentGovernanceWebMapper mapper = new AgentGovernanceWebMapper();

    public AgentApprovalPreviewController(ObjectProvider<AgentApprovalPreviewService> services) {
        this.services = services;
    }

    @GetMapping("/{approvalId}/preview")
    @RequirePermission(permissionCode = "agent:approval:read", resourceCode = "agent:approval", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentGovernanceResponses.ApprovalPreviewResponse>> get(
            @PathVariable Long approvalId
    ) {
        var service = FeatureAvailability.require(services, "AGENT_APPROVAL_PREVIEW_UNAVAILABLE",
                "agent approval preview feature is not configured");
        var preview = service.get(SecurityContextHolder.requireContext(), approvalId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(
                new AgentGovernanceResponses.ApprovalPreviewResponse(
                        mapper.approvalDetail(preview.detail()), preview.capabilityCode(),
                        (long) preview.capabilityVersion(), preview.requesterType(), preview.requesterId(),
                        preview.arguments(), preview.argumentsAvailable(), preview.previewTruncated(), preview.canDecide(),
                        preview.decisionUnavailableReason())));
    }
}
