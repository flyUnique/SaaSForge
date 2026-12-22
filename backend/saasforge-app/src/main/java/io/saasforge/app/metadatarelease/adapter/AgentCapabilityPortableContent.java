package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Complete capability governance with explicit permission slots and a pinned portable compensation dependency. */
public record AgentCapabilityPortableContent(String code, String name, AgentCapabilityKind kind,
        Specification specification, ArtifactRef compensation) {
    public AgentCapabilityPortableContent {
        Objects.requireNonNull(specification); Objects.requireNonNull(kind);
        new AgentCapabilityInstallationService.Definition(code, name, kind, specification.nativeSpecification(specification.permissionLogicalKeys(), null));
        if (compensation != null && (!compensation.key().resourceType().equals("AGENT_CAPABILITY") || compensation.key().metadataScope().equals("GLOBAL"))) throw invalid();
    }
    public record Specification(AgentCapabilityExecutionTarget executionTarget, JsonNode inputSchema, JsonNode outputSchema,
            AgentDataClassification dataClassification, Set<String> permissionLogicalKeys, Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods, Set<String> audiences, AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode, AgentCapabilityIdempotencyMode idempotencyMode, JsonNode retryPolicyPayload,
            JsonNode costModelPayload, long timeoutMillis, long maxInputBytes, long maxOutputBytes) {
        public Specification {
            var nativeValue = new AgentCapabilitySpecification(executionTarget, inputSchema, outputSchema, dataClassification, permissionLogicalKeys,
                    allowedPrincipalTypes, allowedAuthenticationMethods, audiences, riskLevel, minimumApprovalMode, idempotencyMode,
                    retryPolicyPayload, costModelPayload, timeoutMillis, maxInputBytes, maxOutputBytes, null);
            permissionLogicalKeys = nativeValue.requiredPermissions(); allowedPrincipalTypes = nativeValue.allowedPrincipalTypes();
            allowedAuthenticationMethods = nativeValue.allowedAuthenticationMethods(); audiences = nativeValue.audiences();
            inputSchema = nativeValue.inputSchema(); outputSchema = nativeValue.outputSchema(); retryPolicyPayload = nativeValue.retryPolicyPayload(); costModelPayload = nativeValue.costModelPayload();
            if (inputSchema.has("x-saasforge-mcp") || inputSchema.has("x-saasforge-sandbox"))
                throw new IllegalArgumentException("AGENT_CAPABILITY_DEPLOYMENT_PROJECTION_REQUIRED");
            if (!permissionLogicalKeys.equals(java.util.stream.IntStream.range(0, permissionLogicalKeys.size()).mapToObj(AgentCapabilityPortableContent::permissionKey).collect(Collectors.toSet()))) throw invalid();
        }
        @Override public JsonNode inputSchema() { return inputSchema.deepCopy(); }
        @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
        @Override public JsonNode retryPolicyPayload() { return retryPolicyPayload.deepCopy(); }
        @Override public JsonNode costModelPayload() { return costModelPayload.deepCopy(); }
        private AgentCapabilitySpecification nativeSpecification(Set<String> permissions, Long compensationId) {
            return new AgentCapabilitySpecification(executionTarget, inputSchema, outputSchema, dataClassification, permissions, allowedPrincipalTypes,
                    allowedAuthenticationMethods, audiences, riskLevel, minimumApprovalMode, idempotencyMode, retryPolicyPayload, costModelPayload,
                    timeoutMillis, maxInputBytes, maxOutputBytes, compensationId);
        }
    }
    public static AgentCapabilityPortableContent from(AgentCapabilityInstallationService.Definition source, ArtifactRef compensation) {
        var s = source.specification();
        if ((s.compensationCapabilityVersionId() == null) != (compensation == null)) throw invalid();
        var keys = java.util.stream.IntStream.range(0, s.requiredPermissions().size()).mapToObj(AgentCapabilityPortableContent::permissionKey).collect(Collectors.toSet());
        var portable = new Specification(s.executionTarget(), s.inputSchema(), s.outputSchema(), s.dataClassification(), keys, s.allowedPrincipalTypes(),
                s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(), s.retryPolicyPayload(), s.costModelPayload(),
                s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes());
        return new AgentCapabilityPortableContent(source.code(), source.name(), source.kind(), portable, compensation);
    }
    public Map<String, BindingValue.Kind> bindingSlots() {
        var slots = new LinkedHashMap<String, BindingValue.Kind>();
        specification.permissionLogicalKeys().stream().sorted().forEach(key -> slots.put(key, BindingValue.Kind.PERMISSION));
        return Map.copyOf(slots);
    }
    public List<ArtifactRef> dependencies() { return compensation == null ? List.of() : List.of(compensation); }
    /** Complete deployment governance; compensation is a graph edge, resolved only by native publication. */
    public io.saasforge.agent.core.capability.AgentCapabilityDeclaration deploymentDeclaration(Map<String, BindingValue> bindings) {
        var permissions = targetPermissions(bindings);
        return new io.saasforge.agent.core.capability.AgentCapabilityDeclaration(code, name, kind, specification.nativeSpecification(permissions, null));
    }
    private Set<String> targetPermissions(Map<String, BindingValue> bindings) {
        if (!bindingSlots().keySet().equals(bindings.keySet())) throw invalid();
        var permissions = bindings.values().stream().map(value -> {
            if (!(value instanceof BindingValue.PermissionReference permission) || permission.kind() != BindingValue.Kind.PERMISSION) throw invalid();
            return permission.code();
        }).collect(Collectors.toSet());
        if (permissions.size() != bindings.size()) throw invalid();
        return permissions;
    }
    public AgentCapabilityInstallationService.Definition toDefinition(Map<String, BindingValue> bindings, Long compensationId) {
        if (!bindingSlots().keySet().equals(bindings.keySet()) || (compensation == null) != (compensationId == null)) throw invalid();
        var permissions = targetPermissions(bindings);
        return new AgentCapabilityInstallationService.Definition(code, name, kind, specification.nativeSpecification(permissions, compensationId));
    }
    public static String permissionKey(int ordinal) { return "agent.capability.permission." + ordinal; }
    public static String encode(AgentCapabilityPortableContent content) { return AgentCanonicalJson.canonicalValue(content); }
    public static AgentCapabilityPortableContent decode(String value) {
        try { return AgentCanonicalJson.nativeMapper().readValue(value, AgentCapabilityPortableContent.class); }
        catch (Exception failure) { throw new IllegalArgumentException("AGENT_CAPABILITY_PORTABLE_CONTENT_INVALID", failure); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_CAPABILITY_PORTABLE_CONTENT_INVALID"); }
}
