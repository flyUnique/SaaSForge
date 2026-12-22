package io.saasforge.agent.core.definition;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record AgentReleaseContent(
        AgentExecutionMode executionMode,
        String modelProfileCode,
        Set<String> requiredProviderCapabilities,
        String systemInstruction,
        AgentDataClassification inputMessageClassification,
        AgentDataClassification outputMessageClassification,
        JsonNode outputSchema,
        AgentRetentionPolicy retentionPolicy,
        AgentTimingPolicy timingPolicy,
        Set<String> audiences,
        Set<PrincipalType> allowedPrincipalTypes,
        Set<AuthenticationMethod> allowedAuthenticationMethods,
        int maxModelTurns,
        int maxToolCalls,
        int maxWriteActions,
        long maxWallClockMillis,
        long maxInputTokens,
        long maxOutputTokens,
        long maxOutputBytes,
        AgentCapabilityRiskLevel minimumRiskLevel,
        AgentApprovalMode minimumApprovalMode,
        Map<String, Object> modelParameterOverrides,
        AgentConversationExperience conversationExperience
) {
    private static final int MAX_SYSTEM_INSTRUCTION_BYTES = 16_384;

    public AgentReleaseContent(
            AgentExecutionMode executionMode,
            String modelProfileCode,
            Collection<?> requiredProviderCapabilities,
            String systemInstruction,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            JsonNode outputSchema,
            AgentRetentionPolicy retentionPolicy,
            AgentTimingPolicy timingPolicy,
            Set<String> audiences,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            long maxWallClockMillis,
            long maxInputTokens,
            long maxOutputTokens,
            long maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        this(
                executionMode,
                modelProfileCode,
                capabilityCodes(requiredProviderCapabilities),
                systemInstruction,
                inputMessageClassification,
                outputMessageClassification,
                outputSchema,
                retentionPolicy,
                timingPolicy,
                audiences,
                allowedPrincipalTypes,
                allowedAuthenticationMethods,
                maxModelTurns,
                maxToolCalls,
                maxWriteActions,
                maxWallClockMillis,
                maxInputTokens,
                maxOutputTokens,
                maxOutputBytes,
                minimumRiskLevel,
                minimumApprovalMode,
                Map.of(),
                AgentConversationExperience.empty()
        );
    }

    public AgentReleaseContent(
            AgentExecutionMode executionMode,
            String modelProfileCode,
            Set<String> requiredProviderCapabilities,
            String systemInstruction,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            JsonNode outputSchema,
            AgentRetentionPolicy retentionPolicy,
            AgentTimingPolicy timingPolicy,
            Set<String> audiences,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            long maxWallClockMillis,
            long maxInputTokens,
            long maxOutputTokens,
            long maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
        this(
                executionMode, modelProfileCode, requiredProviderCapabilities, systemInstruction,
                inputMessageClassification, outputMessageClassification, outputSchema, retentionPolicy,
                timingPolicy, audiences, allowedPrincipalTypes, allowedAuthenticationMethods, maxModelTurns,
                maxToolCalls, maxWriteActions, maxWallClockMillis, maxInputTokens, maxOutputTokens,
                maxOutputBytes, minimumRiskLevel, minimumApprovalMode, Map.of(),
                AgentConversationExperience.empty()
        );
    }

    public AgentReleaseContent {
        Objects.requireNonNull(executionMode, "executionMode must not be null");
        if (executionMode != AgentExecutionMode.AGENT_LOOP) {
            throw new IllegalArgumentException("executionMode must be AGENT_LOOP");
        }
        modelProfileCode = AgentContracts.requireNonBlank(modelProfileCode, "modelProfileCode");
        requiredProviderCapabilities = AgentContracts.copySortedNonBlankStrings(
                requiredProviderCapabilities,
                "requiredProviderCapabilities"
        );
        systemInstruction = AgentContracts.requireNonBlank(systemInstruction, "systemInstruction");
        if (systemInstruction.getBytes(StandardCharsets.UTF_8).length > MAX_SYSTEM_INSTRUCTION_BYTES) {
            throw new IllegalArgumentException("systemInstruction is too long");
        }
        Objects.requireNonNull(inputMessageClassification, "inputMessageClassification must not be null");
        Objects.requireNonNull(outputMessageClassification, "outputMessageClassification must not be null");
        if (outputSchema == null || !outputSchema.isObject()) {
            throw new IllegalArgumentException("outputSchema must be a JSON object");
        }
        outputSchema = io.saasforge.common.json.JsonContractSupport.canonicalTree(outputSchema);
        Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
        Objects.requireNonNull(timingPolicy, "timingPolicy must not be null");
        audiences = AgentContracts.copySortedNonBlankStrings(audiences, "audiences");
        allowedPrincipalTypes = AgentContracts.copySortedEnums(allowedPrincipalTypes, "allowedPrincipalTypes");
        allowedAuthenticationMethods = AgentContracts.copySortedEnums(allowedAuthenticationMethods, "allowedAuthenticationMethods");
        maxModelTurns = AgentContracts.requirePositive(maxModelTurns, "maxModelTurns");
        maxToolCalls = AgentContracts.requirePositive(maxToolCalls, "maxToolCalls");
        maxWriteActions = AgentContracts.requirePositive(maxWriteActions, "maxWriteActions");
        maxWallClockMillis = AgentContracts.requirePositive(maxWallClockMillis, "maxWallClockMillis");
        maxInputTokens = AgentContracts.requirePositive(maxInputTokens, "maxInputTokens");
        maxOutputTokens = AgentContracts.requirePositive(maxOutputTokens, "maxOutputTokens");
        maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
        Objects.requireNonNull(minimumRiskLevel, "minimumRiskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
        modelParameterOverrides = AgentModelParameterOverrides.copy(modelParameterOverrides);
        Objects.requireNonNull(conversationExperience, "conversationExperience must not be null");
    }


    @Override
    public JsonNode outputSchema() {
        return outputSchema.deepCopy();
    }

    private static Set<String> capabilityCodes(Collection<?> capabilities) {
        Objects.requireNonNull(capabilities, "requiredProviderCapabilities must not be null");
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (Object capability : capabilities) {
            Object requiredCapability = Objects.requireNonNull(capability, "requiredProviderCapability must not be null");
            if (requiredCapability instanceof Enum<?> enumCapability) {
                codes.add(enumCapability.name());
            } else {
                codes.add(requiredCapability.toString());
            }
        }
        return codes;
    }
}
