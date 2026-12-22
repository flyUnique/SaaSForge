package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BusinessReferenceBindingResolver implements EnvironmentBindingResolver {
    private final Map<String, BusinessReferenceBindingProvider> providers;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public BusinessReferenceBindingResolver(Collection<? extends BusinessReferenceBindingProvider> providers) {
        Map<String, BusinessReferenceBindingProvider> indexed = new LinkedHashMap<>();
        for (var provider : Objects.requireNonNull(providers)) {
            String namespace = Objects.requireNonNull(provider).namespace();
            if (namespace == null || namespace.isBlank() || namespace.length() > 256 || !namespace.equals(namespace.trim()))
                throw new IllegalArgumentException("invalid business binding namespace");
            if (indexed.putIfAbsent(namespace, provider) != null) throw new IllegalArgumentException("DUPLICATE_BUSINESS_REFERENCE_BINDING_PROVIDER");
        }
        this.providers = Map.copyOf(indexed);
    }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.BUSINESS_REFERENCE; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requireActor(access); Contract contract = contract(requirement);
        var page = provider(contract.namespace()).candidates(scope, requirement, query);
        if (page.items().size() > query.limit() || page.nextOffset() != null && page.nextOffset() <= query.offset())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_CANDIDATE_INVALID");
        return new BindingCandidatePage(page.items().stream().filter(t -> t.schemaDigest().equals(contract.schemaDigest()))
                .map(t -> new BindingCandidate(new BindingValue.BusinessReference(contract.namespace(), t.key(), t.schemaDigest()),
                        t.label(), t.targetConfigRevision())).toList(), page.nextOffset());
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requireActor(access); Contract contract = contract(requirement);
        if (!(value instanceof BindingValue.BusinessReference reference)) throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!reference.namespace().equals(contract.namespace()) || !reference.schemaDigest().equals(contract.schemaDigest()))
            throw new IllegalArgumentException("RELEASE_TARGET_BUSINESS_REFERENCE_MISMATCH");
        var target = provider(contract.namespace()).resolve(scope, requirement, reference.key())
                .orElseThrow(() -> new IllegalArgumentException("RELEASE_TARGET_BUSINESS_REFERENCE_UNAVAILABLE"));
        if (!target.key().equals(reference.key()) || !target.schemaDigest().equals(reference.schemaDigest()))
            throw new IllegalArgumentException("RELEASE_TARGET_BUSINESS_REFERENCE_MISMATCH");
        return new ResolvedBinding(value, target.targetConfigRevision(), target.targetEvidenceDigest());
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_BUSINESS_REFERENCE_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_BUSINESS_REFERENCE_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_BUSINESS_REFERENCE_UNAVAILABLE"));
        }
    }
    private BusinessReferenceBindingProvider provider(String namespace) {
        var provider = providers.get(namespace);
        if (provider == null) throw new IllegalArgumentException("RELEASE_TARGET_BUSINESS_REFERENCE_UNSUPPORTED");
        return provider;
    }
    private static Contract contract(EnvironmentRequirement requirement) {
        var node = BindingContracts.read(requirement, Set.of("schemaVersion", "namespace", "schemaDigest"));
        return new Contract(BindingContracts.text(node, "namespace"), BindingContracts.digest(node, "schemaDigest"));
    }
    private static void requireActor(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER) throw new IllegalArgumentException("RELEASE_TARGET_BUSINESS_REFERENCE_DENIED");
    }
    private record Contract(String namespace, String schemaDigest) { }
}
