package io.saasforge.app.agent.studio;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.studio.AgentDefinitionCopyService;
import io.saasforge.app.agent.web.AgentAdminTenantOnly;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-definitions/{definitionId}/copies")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentDefinitionCopyController {

    private final ObjectProvider<AgentDefinitionCopyService> copyProvider;
    private final AgentStudioWebMapper mapper = new AgentStudioWebMapper();

    public AgentDefinitionCopyController(ObjectProvider<AgentDefinitionCopyService> copyProvider) {
        this.copyProvider = copyProvider;
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "agent:definition:manage",
            resourceCode = "agent:definition",
            scope = DataScopeType.ALL
    )
    public ResponseEntity<WebResponse<AgentStudioResponses.CopyDefinitionResponse>> copy(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        AgentDefinitionCopyService service = FeatureAvailability.require(
                copyProvider, "AGENT_STUDIO_UNAVAILABLE", "Agent Studio copy is not configured"
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(WebResponse.success(mapper.copied(service.copy(
                        SecurityContextHolder.requireContext(), definitionId, mapper.toCopyDefinition(body)
                ))));
    }
}
