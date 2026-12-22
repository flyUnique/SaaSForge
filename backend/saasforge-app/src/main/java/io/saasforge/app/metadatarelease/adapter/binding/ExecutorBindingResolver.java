package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ExecutorBindingResolver implements EnvironmentBindingResolver {
    private static final NativeMetadataOwner OWNER = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final Map<String, LocalTrustedCapabilityBindingProvider> providers;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public ExecutorBindingResolver(Collection<LocalTrustedCapabilityBindingProvider> providers) {
        Map<String, LocalTrustedCapabilityBindingProvider> indexed = new LinkedHashMap<>();
        for (var provider : Objects.requireNonNull(providers)) {
            var definition = Objects.requireNonNull(Objects.requireNonNull(provider).definition());
            if (indexed.putIfAbsent(definition.capabilityCode(), provider) != null) throw new IllegalArgumentException("DUPLICATE_LOCAL_EXECUTOR_REFERENCE");
        }
        this.providers = Map.copyOf(indexed);
    }
    @Override public java.util.Set<String> requiredPermissions() { return java.util.Set.of("agent:capability:read"); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.CODE_EXECUTOR; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requireAccess(access); Contract contract = contract(requirement);
        var available = providers.entrySet().stream().map(e -> exactDefinition(e.getKey(), e.getValue()))
                .filter(d -> compatible(d, contract) && (query.search().isEmpty() || d.capabilityCode().contains(query.search())))
                .sorted(Comparator.comparing(d -> d.capabilityCode()))
                .map(d -> new BindingCandidate(new BindingValue.CodeReference(kind(), OWNER, d.capabilityCode(),
                        revision(d)), d.capabilityCode(), revision(d))).toList();
        return BindingCandidatePage.slice(available, query);
    }
    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requireAccess(access); Contract contract = contract(requirement);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!reference.owner().equals(OWNER)) throw new IllegalArgumentException("RELEASE_TARGET_EXECUTOR_OWNER_INVALID");
        var provider = providers.get(reference.code());
        if (provider == null) throw unavailable();
        var definition = exactDefinition(reference.code(), provider);
        if (!compatible(definition, contract)) throw unavailable();
        String revision = revision(definition);
        if (!reference.version().equals(revision)) throw unavailable();
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("appId", access.appId().toString(), "revision", revision)));
    }
    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_EXECUTOR_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_EXECUTOR_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_EXECUTOR_UNAVAILABLE"));
        }
    }
    private static LocalTrustedCapabilityDefinition exactDefinition(String code, LocalTrustedCapabilityBindingProvider provider) {
        var current = provider.definition();
        if (!current.capabilityCode().equals(code)) throw unavailable();
        return current;
    }
    private String revision(LocalTrustedCapabilityDefinition definition) {
        return json.digestValue(Map.of("code", definition.capabilityCode(),
                "inputSchema", definition.inputSchemaDigest(), "outputSchema", definition.outputSchemaDigest(),
                "deploymentManifest", definition.deploymentManifestDigest()));
    }
    private static Contract contract(EnvironmentRequirement requirement) {
        var node = BindingContracts.read(requirement, Set.of("schemaVersion", "capabilityCode", "inputSchemaDigest", "outputSchemaDigest"));
        return new Contract(BindingContracts.text(node, "capabilityCode"),
                BindingContracts.digest(node, "inputSchemaDigest"), BindingContracts.digest(node, "outputSchemaDigest"));
    }
    private static boolean compatible(LocalTrustedCapabilityDefinition definition, Contract contract) {
        return definition.capabilityCode().equals(contract.code()) && definition.inputSchemaDigest().equals(contract.input()) && definition.outputSchemaDigest().equals(contract.output());
    }
    private static void requireAccess(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("agent:capability:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_EXECUTOR_DENIED");
    }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("RELEASE_TARGET_EXECUTOR_UNAVAILABLE"); }
    private record Contract(String code, String input, String output) { }
}
