package io.saasforge.agent.core.definition;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record AgentDraftContent(
        String modelProfileCode,
        Map<String, Object> modelParameterOverrides,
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
        AgentConversationExperience conversationExperience,
        List<AgentReleaseCapabilityBinding> capabilityBindings,
        List<AgentReleaseSkillBinding> skillBindings
) {
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final int MAX_SYSTEM_INSTRUCTION_BYTES = 16_384;

    public AgentDraftContent {
        if (modelProfileCode != null) {
            modelProfileCode = requireOptionalText(modelProfileCode, "modelProfileCode");
        }
        modelParameterOverrides = AgentModelParameterOverrides.copy(modelParameterOverrides);
        systemInstruction = systemInstruction == null ? "" : systemInstruction;
        if (systemInstruction.getBytes(StandardCharsets.UTF_8).length > MAX_SYSTEM_INSTRUCTION_BYTES) {
            throw new IllegalArgumentException("systemInstruction is too long");
        }
        Objects.requireNonNull(inputMessageClassification, "inputMessageClassification must not be null");
        Objects.requireNonNull(outputMessageClassification, "outputMessageClassification must not be null");
        if (outputSchema == null || !outputSchema.isObject()) {
            throw new IllegalArgumentException("outputSchema must be a JSON object");
        }
        outputSchema = outputSchema.deepCopy();
        Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
        Objects.requireNonNull(timingPolicy, "timingPolicy must not be null");
        audiences = Set.copyOf(Objects.requireNonNull(audiences, "audiences must not be null"));
        allowedPrincipalTypes = Set.copyOf(Objects.requireNonNull(
                allowedPrincipalTypes,
                "allowedPrincipalTypes must not be null"
        ));
        allowedAuthenticationMethods = Set.copyOf(Objects.requireNonNull(
                allowedAuthenticationMethods,
                "allowedAuthenticationMethods must not be null"
        ));
        requirePositive(maxModelTurns, "maxModelTurns");
        requirePositive(maxToolCalls, "maxToolCalls");
        requirePositive(maxWriteActions, "maxWriteActions");
        requirePositive(maxWallClockMillis, "maxWallClockMillis");
        requirePositive(maxInputTokens, "maxInputTokens");
        requirePositive(maxOutputTokens, "maxOutputTokens");
        requirePositive(maxOutputBytes, "maxOutputBytes");
        Objects.requireNonNull(minimumRiskLevel, "minimumRiskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
        Objects.requireNonNull(conversationExperience, "conversationExperience must not be null");
        capabilityBindings = List.copyOf(Objects.requireNonNull(
                capabilityBindings,
                "capabilityBindings must not be null"
        ));
        skillBindings = List.copyOf(Objects.requireNonNull(skillBindings, "skillBindings must not be null"));
    }

    public static AgentDraftContent empty() {
        return new AgentDraftContent(
                null,
                Map.of(),
                "",
                AgentDataClassification.INTERNAL,
                AgentDataClassification.INTERNAL,
                OBJECT_MAPPER.createObjectNode(),
                new AgentRetentionPolicy(
                        Duration.ofDays(7),
                        Duration.ofDays(3),
                        Duration.ofDays(3),
                        Duration.ofDays(1)
                ),
                new AgentTimingPolicy(Duration.ofMinutes(2)),
                Set.of("admin-web"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                6,
                12,
                1,
                Duration.ofMinutes(5).toMillis(),
                64_000L,
                8_000L,
                512_000L,
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentConversationExperience.empty(),
                List.of(),
                List.of()
        );
    }

    public AgentDraftContent withModelParameterOverrides(Map<String, ?> overrides) {
        Map<String, Object> values = new LinkedHashMap<>();
        Objects.requireNonNull(overrides, "modelParameterOverrides must not be null")
                .forEach(values::put);
        return new AgentDraftContent(
                modelProfileCode,
                values,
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
                conversationExperience,
                capabilityBindings,
                skillBindings
        );
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema.deepCopy();
    }


    private static String requireOptionalText(String value, String field) {
        String trimmed = Objects.requireNonNull(value, field + " must not be null").trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return trimmed;
    }

    private static void requirePositive(long value, String field) {
        if (value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }
}
