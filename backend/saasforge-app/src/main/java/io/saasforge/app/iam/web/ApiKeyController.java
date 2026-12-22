package io.saasforge.app.iam.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.ApiKeyApplicationService;
import io.saasforge.iam.application.ApiKeyCreationResult;
import io.saasforge.iam.application.CreateApiKeyCommand;
import io.saasforge.iam.application.ResetApiKeyCommand;
import io.saasforge.iam.application.UpdateApiKeyCommand;
import io.saasforge.iam.core.apikey.IamApiKey;
import io.saasforge.iam.core.apikey.IamApiKeyStatus;
import io.saasforge.iam.core.apikey.IamApiKeyType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/security/api-keys")
@RequirePrincipal(PrincipalType.SYS_USER)
public class ApiKeyController {

    private final ApiKeyApplicationService apiKeyService;

    public ApiKeyController(ApiKeyApplicationService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    @GetMapping
    @RequirePermission(permissionCode = "iam:api-key:self-read", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<List<ApiKeyResponse>> listApiKeys() {
        SecurityContext context = bearerContext();
        List<ApiKeyResponse> apiKeys = apiKeyService
                .listUserApiKeys(context.appId(), context.tenantId(), context.actor().actorId())
                .stream()
                .map(ApiKeyResponse::from)
                .toList();
        return WebResponse.success(apiKeys);
    }

    @PostMapping
    @RequirePermission(permissionCode = "iam:api-key:self-create", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<ApiKeySecretResponse> createApiKey(@RequestBody CreateApiKeyRequest request) {
        SecurityContext context = bearerContext();
        ApiKeyCreationResult result = apiKeyService.createApiKey(new CreateApiKeyCommand(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                request.keyName(),
                request.keyType(),
                request.scenarioCode(),
                request.noExpiryReason(),
                ordered(request.permissionCodes()),
                ordered(request.allowedIpCidrs()),
                request.expiresAt(),
                context.actor().actorId()
        ));
        return WebResponse.success(ApiKeySecretResponse.from(result));
    }

    @GetMapping("/{apiKeyId}")
    @RequirePermission(permissionCode = "iam:api-key:self-read", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<ApiKeyResponse> getApiKey(@PathVariable Long apiKeyId) {
        SecurityContext context = bearerContext();
        IamApiKey apiKey = apiKeyService.getUserApiKey(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                apiKeyId
        );
        return WebResponse.success(ApiKeyResponse.from(apiKey));
    }

    @PatchMapping("/{apiKeyId}")
    @RequirePermission(permissionCode = "iam:api-key:self-update", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<ApiKeyResponse> updateApiKey(
            @PathVariable Long apiKeyId,
            @RequestBody UpdateApiKeyRequest request
    ) {
        SecurityContext context = bearerContext();
        IamApiKey apiKey = apiKeyService.updateApiKey(new UpdateApiKeyCommand(
                context.appId(),
                context.tenantId(),
                apiKeyId,
                context.actor().actorId(),
                request.keyName(),
                request.permissionCodes(),
                request.allowedIpCidrs(),
                request.expiresAt()
        ));
        return WebResponse.success(ApiKeyResponse.from(apiKey));
    }

    @PostMapping("/{apiKeyId}/reset")
    @RequirePermission(permissionCode = "iam:api-key:self-reset", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<ApiKeySecretResponse> resetApiKey(
            @PathVariable Long apiKeyId,
            @RequestBody(required = false) ResetApiKeyRequest request
    ) {
        SecurityContext context = bearerContext();
        ApiKeyCreationResult result = apiKeyService.resetApiKey(new ResetApiKeyCommand(
                context.appId(),
                context.tenantId(),
                apiKeyId,
                context.actor().actorId(),
                request == null ? null : request.expiresAt()
        ));
        return WebResponse.success(ApiKeySecretResponse.from(result));
    }

    @PatchMapping("/{apiKeyId}/disable")
    @RequirePermission(permissionCode = "iam:api-key:self-update", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> disableApiKey(@PathVariable Long apiKeyId) {
        SecurityContext context = bearerContext();
        apiKeyService.disableApiKey(context.appId(), context.tenantId(), apiKeyId, context.actor().actorId());
        return WebResponse.success(null);
    }

    @PatchMapping("/{apiKeyId}/enable")
    @RequirePermission(permissionCode = "iam:api-key:self-update", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> enableApiKey(@PathVariable Long apiKeyId) {
        SecurityContext context = bearerContext();
        apiKeyService.enableApiKey(context.appId(), context.tenantId(), apiKeyId, context.actor().actorId());
        return WebResponse.success(null);
    }

    @PatchMapping("/{apiKeyId}/revoke")
    @RequirePermission(permissionCode = "iam:api-key:self-revoke", resourceCode = "iam", scope = DataScopeType.ALL)
    public WebResponse<Void> revokeApiKey(@PathVariable Long apiKeyId) {
        SecurityContext context = bearerContext();
        apiKeyService.revokeApiKey(context.appId(), context.tenantId(), apiKeyId, context.actor().actorId());
        return WebResponse.success(null);
    }

    private static SecurityContext bearerContext() {
        SecurityContext context = SecurityContextHolder.requireContext();
        if (context.authMethod() == AuthenticationMethod.API_KEY) {
            throw new ApplicationException(
                    ErrorType.FORBIDDEN,
                    "API_KEY_MANAGEMENT_FORBIDDEN",
                    "api key authentication cannot manage api keys"
            );
        }
        return context;
    }

    private static Set<String> ordered(Set<String> values) {
        if (values == null) {
            return Set.of();
        }
        LinkedHashSet<String> ordered = new LinkedHashSet<>(values);
        ordered.removeIf(value -> value == null || value.isBlank());
        return Collections.unmodifiableSet(ordered);
    }

    public record CreateApiKeyRequest(
            String keyName,
            IamApiKeyType keyType,
            String scenarioCode,
            String noExpiryReason,
            Set<String> permissionCodes,
            Set<String> allowedIpCidrs,
            Instant expiresAt
    ) {
    }

    public record UpdateApiKeyRequest(
            String keyName,
            Set<String> permissionCodes,
            Set<String> allowedIpCidrs,
            Instant expiresAt
    ) {
    }

    public record ResetApiKeyRequest(
            Instant expiresAt
    ) {
    }

    public record ApiKeySecretResponse(
            ApiKeyResponse apiKey,
            String rawApiKey
    ) {
        private static ApiKeySecretResponse from(ApiKeyCreationResult result) {
            return new ApiKeySecretResponse(ApiKeyResponse.from(result.apiKey()), result.rawApiKey());
        }
    }

    public record ApiKeyResponse(
            Long tenantId,
            Long apiKeyId,
            Long userId,
            String keyName,
            String keyPrefix,
            String keyLast4,
            IamApiKeyType keyType,
            String scenarioCode,
            String noExpiryReason,
            IamApiKeyStatus status,
            Set<String> permissionCodes,
            Set<String> allowedIpCidrs,
            Instant expiresAt,
            Instant lastUsedAt,
            String lastUsedIp,
            Instant lastFailedAt,
            Instant lastRiskAt,
            String riskLevel,
            String riskSummary,
            int failureCount,
            int resetCount,
            Instant lastResetAt,
            Long createdBy,
            Instant createdAt,
            Instant updatedAt,
            Instant revokedAt,
            Long revokedBy
    ) {
        private static ApiKeyResponse from(IamApiKey apiKey) {
            return new ApiKeyResponse(
                    apiKey.tenantId(),
                    apiKey.apiKeyId(),
                    apiKey.userId(),
                    apiKey.keyName(),
                    apiKey.keyPrefix(),
                    apiKey.keyLast4(),
                    apiKey.keyType(),
                    apiKey.scenarioCode(),
                    apiKey.noExpiryReason(),
                    apiKey.status(),
                    apiKey.permissionCodes(),
                    apiKey.allowedIpCidrs(),
                    apiKey.expiresAt(),
                    apiKey.lastUsedAt(),
                    apiKey.lastUsedIp(),
                    apiKey.lastFailedAt(),
                    apiKey.lastRiskAt(),
                    apiKey.riskLevel(),
                    apiKey.riskSummary(),
                    apiKey.failureCount(),
                    apiKey.resetCount(),
                    apiKey.lastResetAt(),
                    apiKey.createdBy(),
                    apiKey.createdAt(),
                    apiKey.updatedAt(),
                    apiKey.revokedAt(),
                    apiKey.revokedBy()
            );
        }
    }
}
