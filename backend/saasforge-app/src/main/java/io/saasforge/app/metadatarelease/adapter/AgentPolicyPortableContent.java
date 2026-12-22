package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.util.Map;
import java.util.Objects;

/** Full governance policy with target-owned pinned references; no source native ID is portable. */
public record AgentPolicyPortableContent(String code, AgentPolicyScope scope, String targetLogicalKey, AgentPolicyContent content) {
    public AgentPolicyPortableContent {
        if (!AgentPolicyCodes.RUNTIME.equals(code)) throw invalid(); Objects.requireNonNull(scope); Objects.requireNonNull(content);
        boolean pinned = scope == AgentPolicyScope.AGENT_RELEASE || scope == AgentPolicyScope.CAPABILITY;
        if (pinned && !"agent.policy.target".equals(targetLogicalKey) || !pinned && targetLogicalKey != null) throw invalid();
    }
    public static AgentPolicyPortableContent from(AgentPolicyInstallationService.Definition definition) {
        var scope = definition.target().scope();
        return new AgentPolicyPortableContent(definition.code(), scope,
                scope == AgentPolicyScope.APP || scope == AgentPolicyScope.TENANT ? null : "agent.policy.target", definition.content());
    }
    public Map<String, BindingValue.Kind> bindingSlots() {
        return switch (scope) {
            case APP, TENANT -> Map.of();
            case AGENT_RELEASE -> Map.of(targetLogicalKey, BindingValue.Kind.AGENT_RELEASE);
            case CAPABILITY -> Map.of(targetLogicalKey, BindingValue.Kind.AGENT_CAPABILITY);
        };
    }
    public AgentPolicyInstallationService.Definition toDefinition(Map<String, BindingValue> bindings, Long qualifiedTargetId) {
        if (!bindings.keySet().equals(bindingSlots().keySet())) throw invalid();
        if (targetLogicalKey != null && (!(bindings.get(targetLogicalKey) instanceof BindingValue.CodeReference reference)
                || reference.kind() != bindingSlots().get(targetLogicalKey) || qualifiedTargetId == null || qualifiedTargetId < 1)) throw invalid();
        if (targetLogicalKey == null && qualifiedTargetId != null) throw invalid();
        return new AgentPolicyInstallationService.Definition(code, new AgentPolicyTarget(scope, qualifiedTargetId), content);
    }
    public static String encode(AgentPolicyPortableContent content) { return AgentCanonicalJson.canonicalValue(content); }
    public static AgentPolicyPortableContent decode(String value) {
        try { return AgentCanonicalJson.nativeMapper().readValue(value, AgentPolicyPortableContent.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_POLICY_PORTABLE_INVALID"); }
}
