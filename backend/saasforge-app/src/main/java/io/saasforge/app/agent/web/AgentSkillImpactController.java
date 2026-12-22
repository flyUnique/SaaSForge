package io.saasforge.app.agent.web;

import io.saasforge.agent.application.skill.AgentSkillImpactService;
import io.saasforge.agent.application.skill.AgentSkillImpactService.Mode;
import io.saasforge.agent.application.skill.AgentSkillImpactService.Preview;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.MetadataScopeQueryContract;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-skills/{definitionId}/releases/{releaseId}")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentSkillImpactController implements MetadataScopeQueryContract {
    private final ObjectProvider<AgentSkillImpactService> service;

    public AgentSkillImpactController(ObjectProvider<AgentSkillImpactService> service) {
        this.service = service;
    }

    @GetMapping("/abandonment-impact")
    @RequirePermission(permissionCode = "agent:skill:manage", resourceCode = "agent:skill", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<Preview>> abandonmentImpact(
            @PathVariable Long definitionId,
            @PathVariable Long releaseId,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam(name = "metadataScope") MetadataScope scope,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return preview(scope, definitionId, releaseId, Mode.ABANDON, pageNo, pageSize);
    }

    @GetMapping("/retirement-impact")
    @RequirePermission(permissionCode = "agent:skill:publish", resourceCode = "agent:skill", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<Preview>> retirementImpact(
            @PathVariable Long definitionId,
            @PathVariable Long releaseId,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam(name = "metadataScope") MetadataScope scope,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return preview(scope, definitionId, releaseId, Mode.ORDINARY, pageNo, pageSize);
    }

    @GetMapping("/security-retirement-impact")
    @RequirePermission(permissionCode = "agent:skill:security-retire", resourceCode = "agent:skill", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<Preview>> securityRetirementImpact(
            @PathVariable Long definitionId,
            @PathVariable Long releaseId,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam(name = "metadataScope") MetadataScope scope,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return preview(scope, definitionId, releaseId, Mode.SECURITY, pageNo, pageSize);
    }

    private ResponseEntity<WebResponse<Preview>> preview(MetadataScope scope, Long definitionId, Long releaseId,
            Mode mode, int pageNo, int pageSize) {
        AgentMetadataOwners.requireScope(scope);
        var impact = FeatureAvailability.require(service, "AGENT_SKILL_MANAGEMENT_UNAVAILABLE",
                "agent skill management feature is not configured").preview(
                SecurityContextHolder.requireContext(), scope, definitionId, releaseId, mode, pageNo, pageSize);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(impact));
    }
}
