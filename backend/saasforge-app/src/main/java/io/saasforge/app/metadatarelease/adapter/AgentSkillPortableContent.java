package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.skill.AgentSkillApplicability;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.installation.NativeMetadataOwner;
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
import static io.saasforge.app.metadatarelease.adapter.AgentPortableReferences.requireType;

/** Complete skill body, explicit applicability and environment-free MCP references with exact dependency refs. */
public record AgentSkillPortableContent(String code, String name, String description, String body,
        List<External> resources, Applicability applicability, List<ArtifactRef> skills, List<ArtifactRef> capabilities) {
    public AgentSkillPortableContent {
        code = AgentContracts.requireNonBlank(code, "code"); name = AgentContracts.requireNonBlank(name, "name"); Objects.requireNonNull(applicability);
        new AgentSkillContent(body, JsonNodeFactory.instance.arrayNode(), applicability.nativeRules(applicability.requiredPermissionLogicalKeys()));
        resources = List.copyOf(resources); skills = List.copyOf(skills); capabilities = List.copyOf(capabilities);
        if (resources.size() > AgentSkillExternalReference.MAX_REFERENCES || skills.size() > 512 || capabilities.size() > 512
                || skills.stream().distinct().count() != skills.size() || capabilities.stream().distinct().count() != capabilities.size()) throw invalid();
        for (int index = 0; index < resources.size(); index++) if (!resources.get(index).logicalKey().equals(resourceKey(index))) throw invalid();
        skills.forEach(ref -> requireType(ref, "AGENT_SKILL_RELEASE")); capabilities.forEach(ref -> requireType(ref, "AGENT_CAPABILITY"));
    }
    public record External(AgentSkillExternalReference.Kind type, String logicalKey, Map<String, String> arguments, boolean required) {
        public External {
            Objects.requireNonNull(type); Objects.requireNonNull(logicalKey); arguments = Map.copyOf(arguments);
            if (arguments.size() > 32 || type == AgentSkillExternalReference.Kind.MCP_RESOURCE && !arguments.isEmpty()) throw invalid();
            arguments.forEach((key, value) -> { if (key.isBlank() || key.length() > 200 || value.length() > 8192) throw invalid(); });
        }
    }
    public record Applicability(List<PrincipalType> principalTypes, List<AuthenticationMethod> authenticationMethods,
            List<String> tenantTypes, List<String> requiredPermissionLogicalKeys) {
        public Applicability {
            principalTypes = principalTypes == null ? null : List.copyOf(principalTypes);
            authenticationMethods = authenticationMethods == null ? null : List.copyOf(authenticationMethods);
            tenantTypes = tenantTypes == null ? null : List.copyOf(tenantTypes);
            requiredPermissionLogicalKeys = requiredPermissionLogicalKeys == null ? null : List.copyOf(requiredPermissionLogicalKeys);
            AgentSkillApplicability.validate(rules(principalTypes, authenticationMethods, tenantTypes, requiredPermissionLogicalKeys));
            if (requiredPermissionLogicalKeys != null && !requiredPermissionLogicalKeys.equals(java.util.stream.IntStream.range(0, requiredPermissionLogicalKeys.size()).mapToObj(AgentSkillPortableContent::permissionKey).toList())) throw invalid();
        }
        private JsonNode nativeRules(List<String> permissions) { return rules(principalTypes, authenticationMethods, tenantTypes, permissions); }
        private static JsonNode rules(List<PrincipalType> principals, List<AuthenticationMethod> methods, List<String> tenants, List<String> permissions) {
            var node = JsonNodeFactory.instance.objectNode();
            if (principals != null) principals.forEach(value -> node.withArray("principalTypes").add(value.name()));
            if (methods != null) methods.forEach(value -> node.withArray("authenticationMethods").add(value.name()));
            if (tenants != null) { node.putArray("tenantTypes"); tenants.forEach(value -> node.withArray("tenantTypes").add(value)); }
            if (permissions != null) { node.putArray("requiredPermissions"); permissions.forEach(value -> node.withArray("requiredPermissions").add(value)); }
            if (principals != null && principals.isEmpty() || methods != null && methods.isEmpty()) throw invalid();
            return node;
        }
        private static Applicability from(JsonNode rules) {
            AgentSkillApplicability.validate(rules);
            return new Applicability(rules.has("principalTypes") ? strings(rules.get("principalTypes")).stream().map(PrincipalType::valueOf).toList() : null,
                    rules.has("authenticationMethods") ? strings(rules.get("authenticationMethods")).stream().map(AuthenticationMethod::valueOf).toList() : null,
                    rules.has("tenantTypes") ? strings(rules.get("tenantTypes")) : null,
                    rules.has("requiredPermissions") ? java.util.stream.IntStream.range(0, rules.get("requiredPermissions").size()).mapToObj(AgentSkillPortableContent::permissionKey).toList() : null);
        }
        private static List<String> strings(JsonNode node) {
            var values = new java.util.ArrayList<String>(); node.forEach(value -> values.add(value.textValue())); return List.copyOf(values);
        }
    }
    public static AgentSkillPortableContent from(AgentSkillInstallationService.Definition source, Map<Long, ArtifactRef> skillRefs, Map<Long, ArtifactRef> capabilityRefs) {
        if (!source.skills().stream().map(AgentSkillDependency::skillReleaseId).collect(Collectors.toSet()).equals(skillRefs.keySet())
                || !source.capabilities().stream().map(AgentSkillCapabilityDependency::capabilityVersionId).collect(Collectors.toSet()).equals(capabilityRefs.keySet())) throw invalid();
        var references = AgentSkillExternalReference.parse(source.content().resourceRefs());
        var resources = java.util.stream.IntStream.range(0, references.size()).mapToObj(index -> {
            var ref = references.get(index); return new External(ref.type(), resourceKey(index), ref.arguments(), ref.required());
        }).toList();
        var skills = source.skills().stream().map(binding -> { var ref = skillRefs.get(binding.skillReleaseId()); if (!ref.key().resourceCode().equals(binding.skillRef().skillCode())) throw invalid(); return ref; }).toList();
        var capabilities = source.capabilities().stream().map(binding -> { var ref = capabilityRefs.get(binding.capabilityVersionId()); if (!ref.key().resourceCode().equals(binding.capabilityRef().capabilityCode())) throw invalid(); return ref; }).toList();
        return new AgentSkillPortableContent(source.code(), source.name(), source.description(), source.content().body(), resources,
                Applicability.from(source.content().applicability()), skills, capabilities);
    }
    public List<ArtifactRef> dependencies() { return java.util.stream.Stream.concat(skills.stream(), capabilities.stream()).sorted(ArtifactRef.IDENTITY_COMPARATOR).toList(); }
    public Map<String, BindingValue.Kind> bindingSlots() {
        var slots = new LinkedHashMap<String, BindingValue.Kind>(); resources.forEach(ref -> slots.put(ref.logicalKey(), BindingValue.Kind.valueOf(ref.type().name())));
        if (applicability.requiredPermissionLogicalKeys() != null) applicability.requiredPermissionLogicalKeys().forEach(key -> slots.put(key, BindingValue.Kind.PERMISSION));
        return Map.copyOf(slots);
    }
    /** Materializes only the complete native body; dependency identity resolution remains a separate formal step. */
    public AgentSkillContent toContent(Map<String, BindingValue> bindings, Map<Long, AgentMcpConnection> connections, NativeMetadataOwner owner) {
        if (!bindingSlots().keySet().equals(bindings.keySet()) || !java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())
                || !resources.isEmpty() && !owner.scope().equals(MetadataScope.TENANT)) throw invalid();
        var selectedConnections = resources.stream().map(ref -> {
            var value = bindings.get(ref.logicalKey());
            if (!(value instanceof BindingValue.McpMember member) || member.kind() != BindingValue.Kind.valueOf(ref.type().name())) throw invalid(); return member.connectionId();
        }).collect(Collectors.toSet());
        if (!selectedConnections.equals(connections.keySet())) throw invalid();
        var nativeRefs = JsonNodeFactory.instance.arrayNode();
        for (var reference : resources) {
            var member = (BindingValue.McpMember) bindings.get(reference.logicalKey()); var connection = connections.get(member.connectionId());
            AgentPortableReferences.requireScope(owner, connection.scope());
            if (!(connection.scope().scope() == io.saasforge.metadata.MetadataScope.TENANT) || !connection.id().equals(member.connectionId()) || connection.status() != AgentMcpConnectionStatus.ACTIVE) throw invalid();
            var node = nativeRefs.addObject().put("type", reference.type().name()).put("connectionCode", connection.code()).put("required", reference.required());
            node.put(switch (reference.type()) { case MCP_RESOURCE -> "uri"; case MCP_RESOURCE_TEMPLATE -> "uriTemplate"; case MCP_PROMPT -> "name"; }, member.memberCode());
            if (reference.type() != AgentSkillExternalReference.Kind.MCP_RESOURCE) node.set("arguments", AgentCanonicalJson.nativeMapper().valueToTree(reference.arguments()));
        }
        AgentSkillExternalReference.parse(nativeRefs);
        List<String> permissions = applicability.requiredPermissionLogicalKeys() == null ? null : applicability.requiredPermissionLogicalKeys().stream().map(key -> {
            if (!(bindings.get(key) instanceof BindingValue.PermissionReference permission) || permission.kind() != BindingValue.Kind.PERMISSION) throw invalid(); return permission.code();
        }).toList();
        if (permissions != null && permissions.stream().distinct().count() != permissions.size()) throw invalid();
        var rules = applicability.nativeRules(permissions); AgentSkillApplicability.validate(rules);
        return new AgentSkillContent(body, nativeRefs, rules);
    }
    public AgentSkillInstallationService.Definition toDefinition(Map<String, BindingValue> bindings, Map<Long, AgentMcpConnection> connections,
            Map<ArtifactRef, AgentSkillReleaseSnapshot> skillRows, Map<ArtifactRef, AgentCapabilityVersion> capabilityRows, NativeMetadataOwner owner) {
        if (!Set.copyOf(skills).equals(skillRows.keySet()) || !Set.copyOf(capabilities).equals(capabilityRows.keySet())) throw invalid();
        var nativeContent = toContent(bindings, connections, owner);
        var nativeSkills = skills.stream().map(ref -> { var row = AgentPortableReferences.skill(owner, ref, skillRows.get(ref)); return new AgentSkillDependency(row.id(), new AgentSkillRef(ref.key().resourceCode(), row.releaseNo())); }).toList();
        var nativeCapabilities = capabilities.stream().map(ref -> { var row = AgentPortableReferences.capability(owner, ref, capabilityRows.get(ref)); return new AgentSkillCapabilityDependency(row.id(), row.ref()); }).toList();
        return new AgentSkillInstallationService.Definition(code, name, description, nativeContent, nativeSkills, nativeCapabilities);
    }
    public static String resourceKey(int ordinal) { return "agent.skill.mcp." + ordinal; }
    public static String permissionKey(int ordinal) { return "agent.skill.permission." + ordinal; }
    public static String encode(AgentSkillPortableContent content) { return AgentCanonicalJson.canonicalValue(content); }
    public static AgentSkillPortableContent decode(String value) {
        try { return AgentCanonicalJson.nativeMapper().readValue(value, AgentSkillPortableContent.class); }
        catch (Exception failure) { throw new IllegalArgumentException("AGENT_SKILL_PORTABLE_CONTENT_INVALID", failure); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_SKILL_PORTABLE_CONTENT_INVALID"); }
}
