package io.saasforge.app.agent.web;

import io.saasforge.agent.application.skill.AgentSkillContentQueryService;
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
@RequestMapping("/api/v1/agent-skills")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentSkillContentController {
    private final ObjectProvider<AgentSkillContentQueryService> services;

    public AgentSkillContentController(ObjectProvider<AgentSkillContentQueryService> services) {
        this.services = services;
    }

    @GetMapping("/{definitionId}/releases/{releaseId}/content")
    @RequirePermission(permissionCode = "agent:skill:read", resourceCode = "agent:skill", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentSkillResponses.ContentPreviewResponse>> get(
            @PathVariable Long definitionId, @PathVariable Long releaseId) {
        var service = FeatureAvailability.require(services, "AGENT_SKILL_CONTENT_UNAVAILABLE",
                "agent skill content preview feature is not configured");
        var preview = service.get(SecurityContextHolder.requireContext(), definitionId, releaseId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(
                new AgentSkillResponses.ContentPreviewResponse(preview.definitionId(), preview.releaseId(),
                        preview.releaseNo(), preview.contentHash(), preview.content().body(),
                        preview.content().resourceRefs(), preview.content().applicability())));
    }
}
