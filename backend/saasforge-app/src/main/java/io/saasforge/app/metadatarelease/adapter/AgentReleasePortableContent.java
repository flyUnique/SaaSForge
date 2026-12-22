package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import static io.saasforge.app.metadatarelease.adapter.AgentPortableReferences.requireType;

/** Every frozen release field is explicit; environmental identities are qualified target bindings/files. */
public record AgentReleasePortableContent(String code, String name, String description, Body content,
        List<Capability> capabilities, List<ArtifactRef> skills) {
    public AgentReleasePortableContent {
        code = AgentContracts.requireNonBlank(code, "code"); name = AgentContracts.requireNonBlank(name, "name"); Objects.requireNonNull(content);
        capabilities = List.copyOf(capabilities); skills = List.copyOf(skills);
        if (capabilities.size() > 512 || skills.size() > 512 || capabilities.stream().map(Capability::reference).distinct().count() != capabilities.size()
                || skills.stream().distinct().count() != skills.size()) throw invalid();
        skills.forEach(ref -> requireType(ref, "AGENT_SKILL_RELEASE"));
    }
    public record Capability(ArtifactRef reference, AgentCapabilityRiskLevel riskLevel, AgentApprovalMode minimumApprovalMode) {
        public Capability { requireType(reference, "AGENT_CAPABILITY"); Objects.requireNonNull(riskLevel); Objects.requireNonNull(minimumApprovalMode); }
    }
    public record Conversation(String avatarAttachmentKey, String prologue, List<String> suggestedQuestions, boolean suggestReplies) {
        public Conversation {
            var value = new AgentConversationExperience(null, prologue, suggestedQuestions, suggestReplies);
            if (avatarAttachmentKey != null && !avatarAttachmentKey.equals("agent.release.avatar")) throw invalid();
            prologue = value.prologue(); suggestedQuestions = value.suggestedQuestions();
        }
        private AgentConversationExperience nativeValue(Long avatarId) { return new AgentConversationExperience(avatarId, prologue, suggestedQuestions, suggestReplies); }
    }
    public record Body(AgentExecutionMode executionMode,
            String modelLogicalKey,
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
            Conversation conversationExperience) {
        public Body {
            if (!"agent.release.model".equals(modelLogicalKey)) throw invalid();
            Objects.requireNonNull(conversationExperience);
            var value = new AgentReleaseContent(executionMode,
                    modelLogicalKey,
                    requiredProviderCapabilities,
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
                    modelParameterOverrides,
                    conversationExperience.nativeValue(null));
            outputSchema = value.outputSchema(); requiredProviderCapabilities = value.requiredProviderCapabilities(); audiences = value.audiences();
            allowedPrincipalTypes = value.allowedPrincipalTypes(); allowedAuthenticationMethods = value.allowedAuthenticationMethods();
            modelParameterOverrides = value.modelParameterOverrides();
        }
        @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
        private AgentReleaseContent nativeContent(String modelCode, Long avatarId) {
            return new AgentReleaseContent(executionMode,
                    modelCode,
                    requiredProviderCapabilities,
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
                    modelParameterOverrides,
                    conversationExperience.nativeValue(avatarId));
        }
    }
    public static AgentReleasePortableContent from(AgentReleaseInstallationService.Definition source, Map<Long, ArtifactRef> capabilityRefs,
            Map<Long, ArtifactRef> skillRefs, String avatarAttachmentKey) {
        if (!source.capabilities().stream().map(AgentReleaseCapabilityBinding::capabilityVersionId).collect(Collectors.toSet()).equals(capabilityRefs.keySet())
                || !source.skills().stream().map(AgentReleaseSkillBinding::skillReleaseId).collect(Collectors.toSet()).equals(skillRefs.keySet())
                || (source.content().conversationExperience().avatarFileId() == null) != (avatarAttachmentKey == null)) throw invalid();
        var c = source.content(); var body = new Body(c.executionMode(),
                "agent.release.model",
                c.requiredProviderCapabilities(),
                c.systemInstruction(),
                c.inputMessageClassification(),
                c.outputMessageClassification(),
                c.outputSchema(),
                c.retentionPolicy(),
                c.timingPolicy(),
                c.audiences(),
                c.allowedPrincipalTypes(),
                c.allowedAuthenticationMethods(),
                c.maxModelTurns(),
                c.maxToolCalls(),
                c.maxWriteActions(),
                c.maxWallClockMillis(),
                c.maxInputTokens(),
                c.maxOutputTokens(),
                c.maxOutputBytes(),
                c.minimumRiskLevel(),
                c.minimumApprovalMode(),
                c.modelParameterOverrides(),
                new Conversation(avatarAttachmentKey, c.conversationExperience().prologue(), c.conversationExperience().suggestedQuestions(), c.conversationExperience().suggestReplies()));
        var capabilities = source.capabilities().stream().map(binding -> {
            var ref = capabilityRefs.get(binding.capabilityVersionId());
            if (!ref.key().resourceCode().equals(binding.capabilityRef().capabilityCode())) throw invalid();
            return new Capability(ref, binding.riskLevel(), binding.minimumApprovalMode());
        }).toList();
        var skills = source.skills().stream().map(binding -> {
            var ref = skillRefs.get(binding.skillReleaseId()); if (!ref.key().resourceCode().equals(binding.skillRef().skillCode())) throw invalid(); return ref;
        }).toList();
        return new AgentReleasePortableContent(source.code(), source.name(), source.description(), body, capabilities, skills);
    }
    public List<ArtifactRef> dependencies() {
        return java.util.stream.Stream.concat(capabilities.stream().map(Capability::reference), skills.stream()).sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
    }
    public Map<String, BindingValue.Kind> bindingSlots() {
        var slots = new LinkedHashMap<String, BindingValue.Kind>(); slots.put(content.modelLogicalKey(), BindingValue.Kind.MODEL_PROFILE);
        return Map.copyOf(slots);
    }
    /** Builds the actual target body without inventing unpublished native dependency identities. */
    public AgentReleaseContent toContent(Map<String, BindingValue> bindings, Map<String, TargetFileReference> files, NativeMetadataOwner owner) {
        if (!bindingSlots().keySet().equals(bindings.keySet()) || !java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())) throw invalid();
        var model = reference(bindings.get(content.modelLogicalKey()), BindingValue.Kind.MODEL_PROFILE);
        Long avatarId = null; var avatarKey = content.conversationExperience().avatarAttachmentKey();
        if (!files.keySet().equals(avatarKey == null ? Set.of() : Set.of(avatarKey))) throw invalid();
        if (avatarKey != null) {
            var file = files.get(avatarKey);
            if (!file.sourceAppId().equals(owner.appId()) || owner.tenantId() != null && !file.tenantId().equals(owner.tenantId())
                    || !file.descriptor().logicalKey().equals(avatarKey) || !file.descriptor().purpose().equals("AGENT_AVATAR") || !io.saasforge.agent.core.definition.AgentAvatarMediaTypes.supports(file.descriptor().contentType())) throw invalid();
            avatarId = file.fileId();
        }
        return content.nativeContent(model.code(), avatarId);
    }
    public AgentReleaseInstallationService.Definition toDefinition(Map<String, BindingValue> bindings, Map<String, TargetFileReference> files,
            Map<ArtifactRef, AgentCapabilityVersion> capabilityRows, Map<ArtifactRef, AgentSkillReleaseSnapshot> skillRows, NativeMetadataOwner owner) {
        if (!capabilities.stream().map(Capability::reference).collect(Collectors.toSet()).equals(capabilityRows.keySet())
                || !Set.copyOf(skills).equals(skillRows.keySet())) throw invalid();
        var nativeContent = toContent(bindings, files, owner);
        var nativeCapabilities = capabilities.stream().map(binding -> {
            var row = AgentPortableReferences.capability(owner, binding.reference(), capabilityRows.get(binding.reference()));
            return new AgentReleaseCapabilityBinding(row.id(), row.ref(), binding.riskLevel(), binding.minimumApprovalMode());
        }).toList();
        var nativeSkills = skills.stream().map(ref -> {
            var row = AgentPortableReferences.skill(owner, ref, skillRows.get(ref));
            return new AgentReleaseSkillBinding(row.id(), new AgentSkillRef(ref.key().resourceCode(), row.releaseNo()), row.contentHash());
        }).toList();
        return new AgentReleaseInstallationService.Definition(code, name, description, nativeContent, nativeCapabilities, nativeSkills);
    }
    private static BindingValue.CodeReference reference(BindingValue value, BindingValue.Kind kind) {
        if (!(value instanceof BindingValue.CodeReference ref) || ref.kind() != kind || !ref.owner().scope().equals(MetadataScope.GLOBAL)) throw invalid(); return ref;
    }
    public static String encode(AgentReleasePortableContent value) { return AgentCanonicalJson.canonicalValue(value); }
    public static AgentReleasePortableContent decode(String value) {
        try { return AgentCanonicalJson.nativeMapper().readValue(value, AgentReleasePortableContent.class); }
        catch (Exception failure) { throw new IllegalArgumentException("AGENT_RELEASE_PORTABLE_CONTENT_INVALID", failure); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_RELEASE_PORTABLE_CONTENT_INVALID"); }
}
