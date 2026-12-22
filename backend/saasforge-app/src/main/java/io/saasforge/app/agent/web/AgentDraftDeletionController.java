package io.saasforge.app.agent.web;

import io.saasforge.agent.application.directory.AgentDraftDeletionService;
import io.saasforge.agent.application.directory.AgentDraftDeletionService.DeleteDraft;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.DraftDeletionReceipt;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.MetadataScopeBodyContract;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/agent-definitions/{definitionId}/studio/draft")
@RequirePrincipal(PrincipalType.SYS_USER)
@AgentAdminTenantOnly
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
@RequirePermission(permissionCode = "agent:definition:read", resourceCode = "agent:definition", scope = DataScopeType.ALL)
public class AgentDraftDeletionController {
    private final AgentDraftDeletionService service;

    public AgentDraftDeletionController(AgentDraftDeletionService service) {
        this.service = service;
    }

    @Schema(requiredProperties = {"metadataScope", "draftId", "expectedVersionNo", "reason", "idempotencyKey"})
    public record AgentDraftDeletionRequest(
            @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) JsonNode metadataScope,
            @Schema(implementation = String.class, pattern = "^[1-9][0-9]*$") JsonNode draftId,
            @Schema(implementation = String.class, pattern = "^[0-9]+$") JsonNode expectedVersionNo,
            @Schema(implementation = String.class, minLength = 1, maxLength = 1000) JsonNode reason,
            @Schema(implementation = String.class, pattern = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$") JsonNode idempotencyKey
    ) implements MetadataScopeBodyContract {
        DeleteDraft command() {
            var common = new AgentDirectoryController.DirectoryActionRequest(
                    metadataScope, expectedVersionNo, reason, idempotencyKey).command();
            if (draftId == null || !draftId.isTextual() || !draftId.asString().matches("[1-9][0-9]*")) {
                throw new IllegalArgumentException("Expected a positive string draft ID");
            }
            return new DeleteDraft(common.metadataScope(), Long.valueOf(draftId.asString()), common.expectedVersionNo(),
                    common.reason(), common.idempotencyKey());
        }
    }

    @GetMapping("/delete/operations/{idempotencyKey}")
    @RequirePermission(permissionCode = "agent:definition:delete", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<DraftDeletionReceipt>> receipt(@PathVariable Long definitionId,
            @PathVariable String idempotencyKey,
            @Parameter(schema = @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}))
            @RequestParam MetadataScope metadataScope) {
        var receipt = service.receipt(SecurityContextHolder.requireContext(), definitionId, metadataScope, idempotencyKey);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(receipt));
    }

    @PostMapping("/delete")
    @RequirePermission(permissionCode = "agent:definition:delete", resourceCode = "agent:definition", scope = DataScopeType.ALL)
    public ResponseEntity<WebResponse<DraftDeletionReceipt>> delete(
            @PathVariable Long definitionId, @RequestBody AgentDraftDeletionRequest request) {
        var receipt = service.delete(SecurityContextHolder.requireContext(), definitionId, request.command());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(receipt));
    }
}
