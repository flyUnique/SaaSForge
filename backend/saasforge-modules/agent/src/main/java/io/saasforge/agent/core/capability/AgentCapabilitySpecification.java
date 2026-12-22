package io.saasforge.agent.core.capability;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.Objects;
import java.util.Set;

/** Full current native governance and executable schema contract, independent of version identity. */
public record AgentCapabilitySpecification(AgentCapabilityExecutionTarget executionTarget, JsonNode inputSchema, JsonNode outputSchema,
        AgentDataClassification dataClassification, Set<String> requiredPermissions, Set<PrincipalType> allowedPrincipalTypes,
        Set<AuthenticationMethod> allowedAuthenticationMethods, Set<String> audiences, AgentCapabilityRiskLevel riskLevel,
        AgentApprovalMode minimumApprovalMode, AgentCapabilityIdempotencyMode idempotencyMode, JsonNode retryPolicyPayload,
        JsonNode costModelPayload, long timeoutMillis, long maxInputBytes, long maxOutputBytes, Long compensationCapabilityVersionId) {
    public AgentCapabilitySpecification {
        Objects.requireNonNull(executionTarget); Objects.requireNonNull(dataClassification);
        requiredPermissions = AgentContracts.copySortedNonBlankStrings(requiredPermissions, "requiredPermissions");
        allowedPrincipalTypes = AgentContracts.copySortedEnums(allowedPrincipalTypes, "allowedPrincipalTypes");
        allowedAuthenticationMethods = AgentContracts.copySortedEnums(allowedAuthenticationMethods, "allowedAuthenticationMethods");
        audiences = AgentContracts.copySortedNonBlankStrings(audiences, "audiences");
        Objects.requireNonNull(riskLevel); Objects.requireNonNull(minimumApprovalMode); Objects.requireNonNull(idempotencyMode);
        if (allowedPrincipalTypes.isEmpty() || allowedAuthenticationMethods.isEmpty() || audiences.isEmpty()) throw new IllegalArgumentException("Explicit capability governance required");
        inputSchema = AgentCapabilityDefinitions.schema(inputSchema); outputSchema = AgentCapabilityDefinitions.schema(outputSchema);
        retryPolicyPayload = AgentCapabilityDefinitions.configuration(retryPolicyPayload); costModelPayload = AgentCapabilityDefinitions.configuration(costModelPayload);
        timeoutMillis = AgentContracts.requirePositive(timeoutMillis, "timeoutMillis");
        maxInputBytes = AgentContracts.requirePositive(maxInputBytes, "maxInputBytes"); maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        if (compensationCapabilityVersionId != null) compensationCapabilityVersionId = AgentContracts.requirePositiveId(compensationCapabilityVersionId, "compensationCapabilityVersionId");
    }
    @Override public JsonNode inputSchema() { return inputSchema.deepCopy(); }
    @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
    @Override public JsonNode retryPolicyPayload() { return retryPolicyPayload.deepCopy(); }
    @Override public JsonNode costModelPayload() { return costModelPayload.deepCopy(); }
    public static AgentCapabilitySpecification from(AgentCapabilityVersion row) {
        return new AgentCapabilitySpecification(row.executionTarget(), row.inputSchema(), row.outputSchema(), row.dataClassification(), row.requiredPermissions(),
                row.allowedPrincipalTypes(), row.allowedAuthenticationMethods(), row.audiences(), row.riskLevel(), row.minimumApprovalMode(), row.idempotencyMode(),
                row.retryPolicyPayload(), row.costModelPayload(), row.timeoutMillis(), row.maxInputBytes(), row.maxOutputBytes(), row.compensationCapabilityVersionId());
    }
}
