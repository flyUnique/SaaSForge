package io.saasforge.agent.core.definition;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class AgentReleaseContentHasher {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private AgentReleaseContentHasher() {
    }

    public static String sha256Hex(
            AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings
    ) {
        Objects.requireNonNull(content, "content must not be null");
        Objects.requireNonNull(capabilityBindings, "capabilityBindings must not be null");
        Objects.requireNonNull(skillBindings, "skillBindings must not be null");
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("executionMode", content.executionMode().name());
        root.put("modelProfileCode", content.modelProfileCode());
        ArrayNode providerCapabilities = root.putArray("requiredProviderCapabilities");
        content.requiredProviderCapabilities().forEach(providerCapabilities::add);
        root.put("systemInstruction", content.systemInstruction());
        root.put("inputMessageClassification", content.inputMessageClassification().name());
        root.put("outputMessageClassification", content.outputMessageClassification().name());
        root.set("outputSchema", content.outputSchema());
        ObjectNode retentionPolicy = root.putObject("retentionPolicy");
        retentionPolicy.put("messageContentMillis", content.retentionPolicy().messageContent().toMillis());
        retentionPolicy.put("toolArgumentsMillis", content.retentionPolicy().toolArguments().toMillis());
        retentionPolicy.put("toolResultMillis", content.retentionPolicy().toolResult().toMillis());
        retentionPolicy.put("approvalFrozenArgumentsMillis", content.retentionPolicy().approvalFrozenArguments().toMillis());
        ObjectNode timingPolicy = root.putObject("timingPolicy");
        timingPolicy.put("approvalTtlMillis", content.timingPolicy().approvalTtl().toMillis());
        ArrayNode audiences = root.putArray("audiences");
        content.audiences().forEach(audiences::add);
        ArrayNode principalTypes = root.putArray("allowedPrincipalTypes");
        content.allowedPrincipalTypes().forEach(value -> principalTypes.add(value.name()));
        ArrayNode authenticationMethods = root.putArray("allowedAuthenticationMethods");
        content.allowedAuthenticationMethods().forEach(value -> authenticationMethods.add(value.name()));
        root.put("maxModelTurns", content.maxModelTurns());
        root.put("maxToolCalls", content.maxToolCalls());
        root.put("maxWriteActions", content.maxWriteActions());
        root.put("maxWallClockMillis", content.maxWallClockMillis());
        root.put("maxInputTokens", content.maxInputTokens());
        root.put("maxOutputTokens", content.maxOutputTokens());
        root.put("maxOutputBytes", content.maxOutputBytes());
        root.put("minimumRiskLevel", content.minimumRiskLevel().name());
        root.put("minimumApprovalMode", content.minimumApprovalMode().name());
        root.set("modelParameterOverrides", OBJECT_MAPPER.valueToTree(content.modelParameterOverrides()));
        root.set("conversationExperience", OBJECT_MAPPER.valueToTree(content.conversationExperience()));
        if (!capabilityBindings.isEmpty()) {
            ArrayNode capabilities = root.putArray("capabilityBindings");
            capabilityBindings.stream()
                    .map(binding -> Objects.requireNonNull(binding, "capabilityBindings must not contain null"))
                    .sorted(Comparator.comparing(AgentReleaseCapabilityBinding::capabilityVersionId))
                    .forEach(binding -> {
                        ObjectNode node = capabilities.addObject();
                        node.put("capabilityVersionId", binding.capabilityVersionId());
                        node.put("capabilityCode", binding.capabilityRef().capabilityCode());
                        node.put("capabilityVersion", binding.capabilityRef().capabilityVersion());
                        node.put("riskLevel", binding.riskLevel().name());
                        node.put("minimumApprovalMode", binding.minimumApprovalMode().name());
                    });
        }
        if (!skillBindings.isEmpty()) {
            ArrayNode skills = root.putArray("skillBindings");
            skillBindings.stream()
                    .map(binding -> Objects.requireNonNull(binding, "skillBindings must not contain null"))
                    .sorted(Comparator.comparing(AgentReleaseSkillBinding::skillReleaseId))
                    .forEach(binding -> {
                        ObjectNode node = skills.addObject();
                        node.put("skillReleaseId", binding.skillReleaseId());
                        node.put("skillCode", binding.skillRef().skillCode());
                        node.put("releaseNo", binding.skillRef().releaseNo());
                        node.put("contentHash", binding.contentHash());
                    });
        }
        return AgentCanonicalJson.sha256Hex(root);
    }
}
