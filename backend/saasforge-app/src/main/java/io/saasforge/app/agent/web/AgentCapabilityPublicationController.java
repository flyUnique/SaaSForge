package io.saasforge.app.agent.web;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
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
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/api/v1/agent-capabilities")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AgentCapabilityPublicationController {
    private final ObjectProvider<AgentCapabilityPublicationService> provider;
    private final ObjectMapper mapper;

    public AgentCapabilityPublicationController(ObjectProvider<AgentCapabilityPublicationService> provider, ObjectMapper mapper) {
        this.provider = provider;
        this.mapper = mapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    @GetMapping("/publication-targets")
    @RequirePermission(permissionCode = "agent:capability:manage", resourceCode = "agent:capability", scope = DataScopeType.ALL)
    public WebResponse<List<String>> targets() {
        return WebResponse.success(service().supportedStageTargets(SecurityContextHolder.requireContext()).stream().map(Enum::name).toList());
    }

    @PostMapping("/versions/stage")
    @RequirePermission(permissionCode = "agent:capability:manage", resourceCode = "agent:capability", scope = DataScopeType.ALL)
    public WebResponse<VersionResponse> stage(@RequestBody JsonNode body) {
        if (body == null || !body.isObject()) throw new IllegalArgumentException("Capability draft must be an object");
        try {
            var command = mapper.treeToValue(body, AgentCapabilityPublicationService.StageCommand.class);
            return WebResponse.success(VersionResponse.from(service().stage(SecurityContextHolder.requireContext(), command)));
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new IllegalArgumentException("Invalid capability draft request");
        }
    }

    @PostMapping("/versions/{versionId}/publish")
    @RequirePermission(permissionCode = "agent:capability:publish", resourceCode = "agent:capability", scope = DataScopeType.ALL)
    public WebResponse<VersionResponse> publish(@PathVariable Long versionId, @RequestBody JsonNode body) {
        var request = mutationRequest(body);
        return WebResponse.success(VersionResponse.from(service().publish(SecurityContextHolder.requireContext(), request.scope(), versionId, request.expectedVersionNo())));
    }

    private MutationRequest mutationRequest(JsonNode body) {
        if (body == null || !body.isObject()) throw new IllegalArgumentException("Capability action must be an object");
        try {
            return mapper.treeToValue(body, MutationRequest.class);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw new IllegalArgumentException("Invalid capability action request");
        }
    }

    private AgentCapabilityPublicationService service() {
        return FeatureAvailability.require(provider, "AGENT_CAPABILITY_PUBLICATION_UNAVAILABLE", "Capability publication is unavailable");
    }

    public record MutationRequest(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) io.saasforge.metadata.MetadataScope scope, Long expectedVersionNo) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
        public MutationRequest {
            if (scope == null || expectedVersionNo == null || expectedVersionNo < 0) throw new IllegalArgumentException("Scope and expectedVersionNo are required");
        }
    }

    public record VersionResponse(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope, String capabilityCode, Long versionId, int capabilityVersion,
            long versionNo, String lifecycle, String contentHash) {
        static VersionResponse from(AgentCapabilityVersion row) {
            return new VersionResponse((row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) ? "APP" : "TENANT", row.ref().capabilityCode(), row.id(),
                    row.ref().capabilityVersion(), row.versionNo(), row.status().name(), row.contentHash());
        }
    }
}
