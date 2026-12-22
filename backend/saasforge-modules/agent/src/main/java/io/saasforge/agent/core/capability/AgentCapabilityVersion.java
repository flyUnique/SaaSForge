package io.saasforge.agent.core.capability;


import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record AgentCapabilityVersion(
        Long id,
        MetadataOwner scope,
        Long capabilityId,
        AgentCapabilityRef ref,
        AgentCapabilityKind kind,
        AgentCapabilityExecutionTarget executionTarget,
        AgentCapabilityVersionStatus status,
        JsonNode inputSchema,
        JsonNode outputSchema,
        AgentDataClassification dataClassification,
        Set<String> requiredPermissions,
        Set<PrincipalType> allowedPrincipalTypes,
        Set<AuthenticationMethod> allowedAuthenticationMethods,
        Set<String> audiences,
        AgentCapabilityRiskLevel riskLevel,
        AgentApprovalMode minimumApprovalMode,
        AgentCapabilityIdempotencyMode idempotencyMode,
        JsonNode retryPolicyPayload,
        JsonNode costModelPayload,
        long timeoutMillis,
        long maxInputBytes,
        long maxOutputBytes,
        Long compensationCapabilityVersionId,
        String contentHash,
        Long createdBy,
        Instant publishedAt,
        Long retiredBy,
        Instant retiredAt,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    private static final int MAX_SCHEMA_BYTES = 131_072;
    private static final int MAX_POLICY_BYTES = 16_384;

    public AgentCapabilityVersion {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        capabilityId = AgentContracts.requirePositiveId(capabilityId, "capabilityId");
        Objects.requireNonNull(ref, "ref must not be null");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(executionTarget, "executionTarget must not be null");
        Objects.requireNonNull(status, "status must not be null");
        inputSchema = requireJsonSchema(inputSchema, "inputSchema");
        outputSchema = requireJsonSchema(outputSchema, "outputSchema");
        Objects.requireNonNull(dataClassification, "dataClassification must not be null");
        requiredPermissions = AgentContracts.copySortedNonBlankStrings(requiredPermissions, "requiredPermissions");
        allowedPrincipalTypes = AgentContracts.copySortedEnums(allowedPrincipalTypes, "allowedPrincipalTypes");
        allowedAuthenticationMethods = AgentContracts.copySortedEnums(
                allowedAuthenticationMethods,
                "allowedAuthenticationMethods"
        );
        audiences = AgentContracts.copySortedNonBlankStrings(audiences, "audiences");
        Objects.requireNonNull(riskLevel, "riskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
        Objects.requireNonNull(idempotencyMode, "idempotencyMode must not be null");
        retryPolicyPayload = requireObjectPayload(retryPolicyPayload, "retryPolicyPayload");
        costModelPayload = requireObjectPayload(costModelPayload, "costModelPayload");
        timeoutMillis = AgentContracts.requirePositive(timeoutMillis, "timeoutMillis");
        maxInputBytes = AgentContracts.requirePositive(maxInputBytes, "maxInputBytes");
        maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        if (compensationCapabilityVersionId != null) {
            compensationCapabilityVersionId = AgentContracts.requirePositiveId(
                    compensationCapabilityVersionId,
                    "compensationCapabilityVersionId"
            );
        }
        contentHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
        createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
        if (status == AgentCapabilityVersionStatus.STAGED || status == AgentCapabilityVersionStatus.ABANDONED) {
            if (publishedAt != null) throw new IllegalArgumentException("Unpublished capability has no publication time");
        } else {
            publishedAt = AgentContracts.requireInstant(publishedAt, "publishedAt");
        }
        if (retiredBy != null) {
            retiredBy = AgentContracts.requirePositiveId(retiredBy, "retiredBy");
        }
        if (retiredAt != null) {
            retiredAt = AgentContracts.requireInstant(retiredAt, "retiredAt");
        }
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        updatedAt = AgentContracts.requireInstant(updatedAt, "updatedAt");
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateLifecycle(status, retiredBy, retiredAt);
    }

    public AgentCapabilityVersion activate(Instant now) {
        if (status != AgentCapabilityVersionStatus.STAGED) throw new IllegalStateException("Only STAGED capability can publish");
        return transition(AgentCapabilityVersionStatus.ACTIVE, now, null, null, now);
    }

    public AgentCapabilityVersion retire(Long actorId, Instant now) {
        if (status != AgentCapabilityVersionStatus.ACTIVE) throw new IllegalStateException("Only ACTIVE capability can retire");
        return transition(AgentCapabilityVersionStatus.RETIRED, publishedAt, actorId, now, now);
    }

    private AgentCapabilityVersion transition(AgentCapabilityVersionStatus next, Instant publication,
            Long retiredActor, Instant retirement, Instant now) {
        return new AgentCapabilityVersion(id, scope, capabilityId, ref, kind, executionTarget, next, inputSchema,
                outputSchema, dataClassification, requiredPermissions, allowedPrincipalTypes, allowedAuthenticationMethods,
                audiences, riskLevel, minimumApprovalMode, idempotencyMode, retryPolicyPayload, costModelPayload,
                timeoutMillis, maxInputBytes, maxOutputBytes, compensationCapabilityVersionId, contentHash,
                createdBy, publication, retiredActor, retirement, createdAt, now, versionNo + 1);
    }

    @Override
    public JsonNode inputSchema() {
        return inputSchema.deepCopy();
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema.deepCopy();
    }

    @Override
    public JsonNode retryPolicyPayload() {
        return retryPolicyPayload.deepCopy();
    }

    @Override
    public JsonNode costModelPayload() {
        return costModelPayload.deepCopy();
    }

    private static JsonNode requireJsonSchema(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isObject() && !value.isBoolean()) {
            throw new IllegalArgumentException(field + " must be a JSON Schema object or boolean");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_SCHEMA_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return io.saasforge.common.json.JsonContractSupport.canonicalTree(value);
    }

    private static JsonNode requireObjectPayload(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isObject()) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_POLICY_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return io.saasforge.common.json.JsonContractSupport.canonicalTree(value);
    }

    private static void validateLifecycle(
            AgentCapabilityVersionStatus status,
            Long retiredBy,
            Instant retiredAt
    ) {
        if (status != AgentCapabilityVersionStatus.RETIRED && (retiredBy != null || retiredAt != null)) {
            throw new IllegalArgumentException("ACTIVE capability version must not contain retirement fields");
        }
        if (status == AgentCapabilityVersionStatus.RETIRED && (retiredBy == null || retiredAt == null)) {
            throw new IllegalArgumentException("RETIRED capability version requires retiredBy and retiredAt");
        }
    }
}
