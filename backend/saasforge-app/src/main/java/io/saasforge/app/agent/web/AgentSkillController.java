package io.saasforge.app.agent.web;


import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.skill.AgentSkillService;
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
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/agent-skills")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentSkillController implements io.saasforge.app.web.support.MetadataScopeQueryContract {

    private static final String RESOURCE_CODE = "agent:skill";

    private final ObjectProvider<AgentSkillService> serviceProvider;
    private final AgentSkillWebMapper mapper;

    public AgentSkillController(ObjectProvider<AgentSkillService> serviceProvider) {
        this.serviceProvider = serviceProvider;
        this.mapper = new AgentSkillWebMapper();
    }

    @GetMapping
    @RequirePermission(permissionCode = "agent:skill:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.DefinitionPageResponse> list(
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"})) @RequestParam(name = "metadataScope", defaultValue = "TENANT") io.saasforge.metadata.MetadataScope scope,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long afterDefinitionId
    ) {
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(mapper.definitionPage(service().list(
                context,
                scope,
                pageSize,
                afterDefinitionId == null ? 0L : afterDefinitionId
        )));
    }

    @GetMapping("/{definitionId}")
    @RequirePermission(permissionCode = "agent:skill:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.DefinitionDetailResponse> get(@PathVariable Long definitionId) {
        return WebResponse.success(mapper.definitionDetail(service().get(
                SecurityContextHolder.requireContext(),
                definitionId
        )));
    }

    @PostMapping
    @RequirePermission(permissionCode = "agent:skill:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.DefinitionDetailResponse> create(@RequestBody JsonNode body) {
        return WebResponse.success(mapper.definitionDetail(service().create(
                SecurityContextHolder.requireContext(),
                mapper.toCreateDefinition(body)
        )));
    }

    @PostMapping("/{definitionId}/releases")
    @RequirePermission(permissionCode = "agent:skill:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.ReleaseDetailResponse> createRelease(
            @PathVariable Long definitionId,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.releaseDetail(service().createRelease(
                SecurityContextHolder.requireContext(),
                mapper.toCreateRelease(definitionId, body)
        )));
    }

    @PostMapping("/{definitionId}/releases/{releaseId}/publish")
    @RequirePermission(permissionCode = "agent:skill:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.ReleaseDetailResponse> publish(
            @PathVariable Long definitionId,
            @PathVariable Long releaseId,
            @RequestBody JsonNode body
    ) {
        return WebResponse.success(mapper.releaseDetail(service().publish(
                SecurityContextHolder.requireContext(),
                mapper.toPublishRelease(definitionId, releaseId, body)
        )));
    }

    @PostMapping("/{definitionId}/releases/{releaseId}/abandon")
    @RequirePermission(permissionCode = "agent:skill:manage", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.SkillOperationResponse> abandon(
            @PathVariable Long definitionId, @PathVariable Long releaseId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentSkillRequests.SkillLifecycleRequest.class)))
            @RequestBody JsonNode body) {
        return WebResponse.success(mapper.operation(service().abandon(SecurityContextHolder.requireContext(),
                mapper.toReleaseAction(definitionId, releaseId, body))));
    }

    @PostMapping("/{definitionId}/releases/{releaseId}/retire")
    @RequirePermission(permissionCode = "agent:skill:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.SkillOperationResponse> retire(
            @PathVariable Long definitionId, @PathVariable Long releaseId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentSkillRequests.SkillLifecycleRequest.class)))
            @RequestBody JsonNode body) {
        return WebResponse.success(mapper.operation(service().retire(SecurityContextHolder.requireContext(),
                mapper.toReleaseAction(definitionId, releaseId, body))));
    }

    @PostMapping("/{definitionId}/releases/{releaseId}/security-retire")
    @RequirePermission(permissionCode = "agent:skill:security-retire", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.SkillOperationResponse> securityRetire(
            @PathVariable Long definitionId, @PathVariable Long releaseId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentSkillRequests.SkillLifecycleRequest.class)))
            @RequestBody JsonNode body) {
        return WebResponse.success(mapper.operation(service().securityRetire(SecurityContextHolder.requireContext(),
                mapper.toReleaseAction(definitionId, releaseId, body))));
    }

    @PostMapping("/{definitionId}/delete-empty")
    @RequirePermission(permissionCode = "agent:skill:delete", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<AgentSkillResponses.SkillOperationResponse> deleteEmpty(
            @PathVariable Long definitionId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content = @Content(
                    mediaType = "application/json", schema = @Schema(implementation = AgentSkillRequests.SkillLifecycleRequest.class)))
            @RequestBody JsonNode body) {
        return WebResponse.success(mapper.operation(service().deleteEmpty(SecurityContextHolder.requireContext(),
                mapper.toDeleteEmpty(definitionId, body))));
    }

    @GetMapping("/operations/{idempotencyKey}")
    @RequirePermission(permissionCode = "agent:skill:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<AgentSkillResponses.SkillOperationResponse>> operation(
            @PathVariable String idempotencyKey,
            @io.swagger.v3.oas.annotations.Parameter(schema = @io.swagger.v3.oas.annotations.media.Schema(
                    implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam(name = "metadataScope") io.saasforge.metadata.MetadataScope scope) {
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        var operation = service().operation(SecurityContextHolder.requireContext(), scope, idempotencyKey);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(mapper.operation(operation)));
    }

    private AgentSkillService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AGENT_SKILL_MANAGEMENT_UNAVAILABLE",
                "agent skill management feature is not configured"
        );
    }
}
