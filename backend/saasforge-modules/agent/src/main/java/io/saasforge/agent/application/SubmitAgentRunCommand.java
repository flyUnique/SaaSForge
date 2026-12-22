package io.saasforge.agent.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record SubmitAgentRunCommand(
        AgentRuntimeScope scope,
        Long threadId,
        Long agentDefinitionId,
        Long agentReleaseId,
        PrincipalType principalType,
        Long principalId,
        AuthenticationMethod authenticationMethod,
        Long sessionId,
        String appCode,
        String appName,
        long appVersion,
        String traceId,
        Map<String, Object> asyncJobMetadata,
        String roleDigest,
        String permissionDigest,
        String dataScopeDigest,
        String orgContextDigest,
        String idempotencyKey,
        String requestHash,
        JsonNode userMessageContent,
        AgentDataClassification dataClassification,
        String safeSummary,
        Instant retentionExpiresAt,
        Instant deadlineAt,
        AgentExecutionPurpose executionPurpose
) {
    public SubmitAgentRunCommand(
            AgentRuntimeScope scope,
            Long threadId,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType principalType,
            Long principalId,
            AuthenticationMethod authenticationMethod,
            Long sessionId,
            String appCode,
            String appName,
            long appVersion,
            String traceId,
            Map<String, Object> asyncJobMetadata,
            String roleDigest,
            String permissionDigest,
            String dataScopeDigest,
            String orgContextDigest,
            String idempotencyKey,
            String requestHash,
            JsonNode userMessageContent,
            AgentDataClassification dataClassification,
            String safeSummary,
            Instant retentionExpiresAt,
            Instant deadlineAt
    ) {
        this(
                scope, threadId, agentDefinitionId, agentReleaseId, principalType, principalId,
                authenticationMethod, sessionId, appCode, appName, appVersion, traceId, asyncJobMetadata,
                roleDigest, permissionDigest, dataScopeDigest, orgContextDigest, idempotencyKey, requestHash,
                userMessageContent, dataClassification, safeSummary, retentionExpiresAt, deadlineAt,
                AgentExecutionPurpose.PRODUCTION
        );
    }

    public SubmitAgentRunCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        threadId = threadId == null ? null : AgentContracts.requirePositiveId(threadId, "threadId");
        agentDefinitionId = AgentContracts.requirePositiveId(agentDefinitionId, "agentDefinitionId");
        agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
        AgentCallerContexts.requireRegisteredCallerType(principalType);
        principalId = AgentContracts.requirePositiveId(principalId, "principalId");
        Objects.requireNonNull(authenticationMethod, "authenticationMethod must not be null");
        sessionId = AgentContracts.requirePositiveId(sessionId, "sessionId");
        appCode = AgentContracts.requireNonBlank(appCode, "appCode");
        appName = AgentContracts.requireNonBlank(appName, "appName");
        appVersion = AgentContracts.requireNonNegative(appVersion, "appVersion");
        traceId = AgentContracts.requireNonBlank(traceId, "traceId");
        asyncJobMetadata = copyMetadata(asyncJobMetadata);
        roleDigest = AgentContracts.requireLowercaseHex64(roleDigest, "roleDigest");
        permissionDigest = AgentContracts.requireLowercaseHex64(permissionDigest, "permissionDigest");
        dataScopeDigest = AgentContracts.requireLowercaseHex64(dataScopeDigest, "dataScopeDigest");
        orgContextDigest = AgentContracts.requireLowercaseHex64(orgContextDigest, "orgContextDigest");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        requestHash = AgentContracts.requireLowercaseHex64(requestHash, "requestHash");
        userMessageContent = Objects.requireNonNull(userMessageContent, "userMessageContent must not be null")
                .deepCopy();
        Objects.requireNonNull(dataClassification, "dataClassification must not be null");
        safeSummary = AgentContracts.requireNonBlank(safeSummary, "safeSummary");
        retentionExpiresAt = AgentContracts.requireInstant(retentionExpiresAt, "retentionExpiresAt");
        deadlineAt = AgentContracts.requireInstant(deadlineAt, "deadlineAt");
        Objects.requireNonNull(executionPurpose, "executionPurpose must not be null");
    }

    public AgentRuntimeScope runtimeScope() {
        return scope;
    }

    private static Map<String, Object> copyMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copied = new LinkedHashMap<>();
        metadata.forEach((key, value) -> copied.put(
                AgentContracts.requireNonBlank(key, "asyncJobMetadata key"),
                Objects.requireNonNull(value, "asyncJobMetadata value must not be null")
        ));
        return Map.copyOf(copied);
    }
}
