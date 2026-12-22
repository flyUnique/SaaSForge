package io.saasforge.app.metadatarelease.adapter;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.core.metadata.SandboxTemplateSpec;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Provider deployment locations and credential references are target-owned binding material. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({@JsonSubTypes.Type(value = SandboxPortableContent.Template.class, name = "TEMPLATE"),
        @JsonSubTypes.Type(value = SandboxPortableContent.Profile.class, name = "PROFILE"),
        @JsonSubTypes.Type(value = SandboxPortableContent.Route.class, name = "PROVIDER_ROUTE")})
public sealed interface SandboxPortableContent permits SandboxPortableContent.Template, SandboxPortableContent.Profile, SandboxPortableContent.Route {
    private static ObjectMapper mapper() {
        return JsonContractSupport.strictMapper().rebuild()
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES).build();
    }
    String code();
    int version();
    boolean enabled();
    Map<String, BindingValue.Kind> bindingSlots();
    SandboxConfigurationInstallationService.Content toDefinition(Map<String, BindingValue> bindings);

    record Template(String code, int version, SandboxTemplateSpec spec, boolean enabled) implements SandboxPortableContent {
        public Template { identity(code, version); Objects.requireNonNull(spec); }
        public Map<String, BindingValue.Kind> bindingSlots() { return Map.of(); }
        public SandboxConfigurationInstallationService.Content toDefinition(Map<String, BindingValue> bindings) {
            empty(bindings); return new SandboxConfigurationInstallationService.Template(code, version, spec.canonicalJson(), enabled);
        }
    }
    record Profile(String code, int version, long ttlSeconds, boolean networkAllowed,
            boolean backgroundProcessAllowed, boolean enabled) implements SandboxPortableContent {
        public Profile { identity(code, version); if (ttlSeconds < 1) throw invalid(); }
        public Map<String, BindingValue.Kind> bindingSlots() { return Map.of(); }
        public SandboxConfigurationInstallationService.Content toDefinition(Map<String, BindingValue> bindings) {
            empty(bindings); return new SandboxConfigurationInstallationService.Profile(code, version, ttlSeconds, networkAllowed, backgroundProcessAllowed, enabled);
        }
    }
    record Route(String code, int version, String configurationLogicalKey, Set<String> configurationFields,
            String requiredProtocolVersion, boolean enabled) implements SandboxPortableContent {
        public Route {
            identity(code, version);
            if (!"sandbox.route.configuration".equals(configurationLogicalKey) || requiredProtocolVersion == null || requiredProtocolVersion.isBlank()) throw invalid();
            configurationFields = Set.copyOf(configurationFields);
            if (configurationFields.size() > 100 || configurationFields.stream().anyMatch(field -> !field.matches("[A-Za-z][A-Za-z0-9_]{0,127}"))) throw invalid();
        }
        public Map<String, BindingValue.Kind> bindingSlots() { return Map.of(configurationLogicalKey, BindingValue.Kind.SANDBOX_ROUTE); }
        public SandboxConfigurationInstallationService.Content toDefinition(Map<String, BindingValue> bindings) { throw invalid(); }
        public SandboxConfigurationInstallationService.ProviderRoute toDefinition(Map<String, BindingValue> bindings,
                SandboxConfigurationInstallationService.ProviderRoute qualifiedTarget) {
            if (!bindings.keySet().equals(bindingSlots().keySet()) || !(bindings.get(configurationLogicalKey) instanceof BindingValue.CodeReference reference)
                    || reference.kind() != BindingValue.Kind.SANDBOX_ROUTE || !reference.code().equals(qualifiedTarget.code())
                    || !reference.version().equals(Integer.toString(qualifiedTarget.version())) || !qualifiedTarget.enabled()
                    || !qualifiedTarget.protocolVersion().equals(requiredProtocolVersion)
                    || !fields(qualifiedTarget.routeSnapshot()).equals(configurationFields)) throw invalid();
            return new SandboxConfigurationInstallationService.ProviderRoute(code, version, qualifiedTarget.templateScope(), qualifiedTarget.templateCode(),
                    qualifiedTarget.templateVersion(), qualifiedTarget.providerCode(), qualifiedTarget.protocolVersion(), qualifiedTarget.routeSnapshot(), enabled);
        }
    }
    static SandboxPortableContent from(SandboxConfigurationInstallationService.Content content) {
        return switch (content) {
            case SandboxConfigurationInstallationService.Template template -> new Template(template.code(), template.version(), SandboxTemplateSpec.fromJson(template.templateSnapshot()), template.enabled());
            case SandboxConfigurationInstallationService.Profile profile -> new Profile(profile.code(), profile.version(), profile.ttlSeconds(), profile.networkAllowed(), profile.backgroundProcessAllowed(), profile.enabled());
            case SandboxConfigurationInstallationService.ProviderRoute route -> new Route(route.code(), route.version(), "sandbox.route.configuration", fields(route.routeSnapshot()), route.protocolVersion(), route.enabled());
        };
    }
    static String encode(SandboxPortableContent content) { return JsonContractSupport.canonicalJson(mapper().valueToTree(content)); }
    static SandboxPortableContent decode(String content) {
        try { return mapper().readValue(content, SandboxPortableContent.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static Set<String> fields(String snapshot) {
        try {
            var node = mapper().readTree(snapshot); if (!node.isObject()) throw invalid();
            var result = new java.util.HashSet<String>(); node.propertyNames().iterator().forEachRemaining(result::add); return Set.copyOf(result);
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private static void identity(String code, int version) { if (code == null || !code.matches("[A-Za-z][A-Za-z0-9._-]{0,127}") || version < 1) throw invalid(); }
    private static void empty(Map<String, BindingValue> bindings) { if (!bindings.isEmpty()) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SANDBOX_PORTABLE_INVALID"); }
}
