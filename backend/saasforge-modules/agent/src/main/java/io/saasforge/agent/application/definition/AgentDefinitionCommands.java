package io.saasforge.agent.application.definition;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class AgentDefinitionCommands {

    private AgentDefinitionCommands() {
    }

public record CreateDefinition(
            MetadataScope scope,
            String code,
            String name,
            String description
    ) {

        public CreateDefinition {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            code = AgentContracts.requireNonBlank(code, "code");
            name = AgentContracts.requireNonBlank(name, "name");
            if (description != null) {
                description = description.trim();
            }
        }
    }

    public record CreateRelease(
            MetadataScope scope,
            Long definitionId,
            String systemInstruction,
            String modelProfileCode,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            JsonNode outputSchema,
            AgentRetentionPolicy retentionPolicy,
            AgentTimingPolicy timingPolicy,
            Set<AgentCapabilityRef> capabilityRefs,
            Set<AgentSkillRef> skillRefs,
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
            String idempotencyKey,
            Map<String, Object> modelParameterOverrides,
            AgentConversationExperience conversationExperience
    ) {

        public CreateRelease(
                MetadataScope scope,
                Long definitionId,
                String systemInstruction,
                String modelProfileCode,
                AgentDataClassification inputMessageClassification,
                AgentDataClassification outputMessageClassification,
                JsonNode outputSchema,
                AgentRetentionPolicy retentionPolicy,
                AgentTimingPolicy timingPolicy,
                Set<AgentCapabilityRef> capabilityRefs,
                Set<AgentSkillRef> skillRefs,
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
                String idempotencyKey
        ) {
            this(
                    scope, definitionId, systemInstruction, modelProfileCode, inputMessageClassification,
                    outputMessageClassification, outputSchema, retentionPolicy, timingPolicy, capabilityRefs,
                    skillRefs, audiences, allowedPrincipalTypes, allowedAuthenticationMethods, maxModelTurns,
                    maxToolCalls, maxWriteActions, maxWallClockMillis, maxInputTokens, maxOutputTokens,
                    maxOutputBytes, minimumRiskLevel, minimumApprovalMode, idempotencyKey, Map.of(),
                    AgentConversationExperience.empty()
            );
        }

        public CreateRelease {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            systemInstruction = AgentContracts.requireNonBlank(systemInstruction, "systemInstruction");
            modelProfileCode = AgentContracts.requireNonBlank(modelProfileCode, "modelProfileCode");
            Objects.requireNonNull(inputMessageClassification, "inputMessageClassification must not be null");
            Objects.requireNonNull(outputMessageClassification, "outputMessageClassification must not be null");
            Objects.requireNonNull(outputSchema, "outputSchema must not be null");
            outputSchema = outputSchema.deepCopy();
            Objects.requireNonNull(retentionPolicy, "retentionPolicy must not be null");
            Objects.requireNonNull(timingPolicy, "timingPolicy must not be null");
            capabilityRefs = copyCapabilityRefs(capabilityRefs);
            skillRefs = copySkillRefs(skillRefs);
            audiences = AgentContracts.copySortedNonBlankStrings(audiences, "audiences");
            allowedPrincipalTypes = AgentContracts.copySortedEnums(allowedPrincipalTypes, "allowedPrincipalTypes");
            allowedAuthenticationMethods = AgentContracts.copySortedEnums(
                    allowedAuthenticationMethods,
                    "allowedAuthenticationMethods"
            );
            maxModelTurns = AgentContracts.requirePositive(maxModelTurns, "maxModelTurns");
            maxToolCalls = AgentContracts.requirePositive(maxToolCalls, "maxToolCalls");
            maxWriteActions = AgentContracts.requirePositive(maxWriteActions, "maxWriteActions");
            maxWallClockMillis = AgentContracts.requirePositive(maxWallClockMillis, "maxWallClockMillis");
            maxInputTokens = AgentContracts.requirePositive(maxInputTokens, "maxInputTokens");
            maxOutputTokens = AgentContracts.requirePositive(maxOutputTokens, "maxOutputTokens");
            maxOutputBytes = AgentContracts.requirePositive(maxOutputBytes, "maxOutputBytes");
            Objects.requireNonNull(minimumRiskLevel, "minimumRiskLevel must not be null");
            Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
            idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
            modelParameterOverrides = Map.copyOf(Objects.requireNonNull(
                    modelParameterOverrides,
                    "modelParameterOverrides must not be null"
            ));
            Objects.requireNonNull(conversationExperience, "conversationExperience must not be null");
        }

        @Override
        public JsonNode outputSchema() {
            return outputSchema.deepCopy();
        }
    }

    public record PublishRelease(
            MetadataScope scope,
            Long definitionId,
            Long releaseId,
            long expectedVersionNo
    ) {

        public PublishRelease {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            releaseId = AgentContracts.requirePositiveId(releaseId, "releaseId");
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
        }
    }

    public record PutAlias(
            MetadataScope scope,
            Long definitionId,
            String aliasCode,
            Long releaseId,
            long expectedVersionNo
    ) {

        public PutAlias {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            aliasCode = AgentContracts.requireNonBlank(aliasCode, "aliasCode");
            releaseId = AgentContracts.requirePositiveId(releaseId, "releaseId");
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
        }
    }

    private static Set<AgentCapabilityRef> copyCapabilityRefs(Set<AgentCapabilityRef> capabilityRefs) {
        Objects.requireNonNull(capabilityRefs, "capabilityRefs must not be null");
        return capabilityRefs.stream()
                .map(ref -> Objects.requireNonNull(ref, "capabilityRefs must not contain null"))
                .sorted(Comparator.comparing(AgentCapabilityRef::capabilityCode)
                        .thenComparingInt(AgentCapabilityRef::capabilityVersion))
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new),
                        Collections::unmodifiableSet
                ));
    }

    private static Set<AgentSkillRef> copySkillRefs(Set<AgentSkillRef> skillRefs) {
        Objects.requireNonNull(skillRefs, "skillRefs must not be null");
        return skillRefs.stream()
                .map(ref -> Objects.requireNonNull(ref, "skillRefs must not contain null"))
                .sorted(Comparator.comparing(AgentSkillRef::skillCode)
                        .thenComparingInt(AgentSkillRef::releaseNo))
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new),
                        Collections::unmodifiableSet
                ));
    }
}
