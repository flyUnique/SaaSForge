package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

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
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.security.PrincipalType;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Registered protocol compatibility; route-specific external readiness is a separate gate. */
public final class SandboxProviderBindingResolver implements EnvironmentBindingResolver {
    private static final NativeMetadataOwner OWNER = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final SandboxProviderRegistry providers;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public SandboxProviderBindingResolver(SandboxProviderRegistry providers) {
        this.providers = Objects.requireNonNull(providers, "providers must not be null");
    }
    @Override public java.util.Set<String> requiredPermissions() { return java.util.Set.of("sandbox:config:read"); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.SANDBOX_PROVIDER; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        var available = providers.listRegistered().stream().filter(p -> compatible(p, contract)
                        && (query.search().isEmpty() || p.providerCode().contains(query.search())))
                .sorted(Comparator.comparing(SandboxProviderBinding::providerCode))
                .map(p -> new BindingCandidate(new BindingValue.CodeReference(kind(), OWNER, p.providerCode(), p.protocolVersion()),
                        p.providerCode(), revision(p))).toList();
        return BindingCandidatePage.slice(available, query);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!OWNER.equals(reference.owner())) throw new IllegalArgumentException("RELEASE_TARGET_SANDBOX_OWNER_INVALID");
        var provider = providers.require(reference.code(), reference.version());
        if (!compatible(provider, contract)) throw new IllegalArgumentException("RELEASE_TARGET_SANDBOX_INCOMPATIBLE");
        String revision = revision(provider);
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("appId", access.appId().toString(), "provider", revision)));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_SANDBOX_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException | SandboxProviderUnavailableException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_SANDBOX_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_SANDBOX_UNAVAILABLE"));
        }
    }

    private Contract contract(ReleaseAccess access, EnvironmentRequirement requirement) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("sandbox:config:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_SANDBOX_DENIED");
        var value = BindingContracts.read(requirement, Set.of("schemaVersion", "protocolVersion", "routeScope", "requiredOperations"));
        MetadataScope scope = MetadataScope.valueOf(BindingContracts.text(value, "routeScope"));
        if (scope == MetadataScope.GLOBAL && !access.securityContext().isSuperAdmin())
            throw new IllegalArgumentException("RELEASE_TARGET_SANDBOX_GLOBAL_DENIED");
        return new Contract(BindingContracts.text(value, "protocolVersion"), scope,
                BindingContracts.enums(value, "requiredOperations", SandboxOperationType.class));
    }
    private static boolean compatible(SandboxProviderBinding provider, Contract contract) {
        var declaration = provider.provider().conformanceDeclaration();
        return provider.protocolVersion().equals(contract.protocol()) && provider.provider().allowedRouteScopes().contains(contract.scope())
                && declaration.bindingPreparation() && declaration.supportedOperations().containsAll(contract.operations());
    }
    private String revision(SandboxProviderBinding binding) {
        return io.saasforge.sandbox.core.metadata.SandboxProviderDefinitionDigest.digest(binding);
    }
    private record Contract(String protocol, MetadataScope scope, Set<SandboxOperationType> operations) { }
}
