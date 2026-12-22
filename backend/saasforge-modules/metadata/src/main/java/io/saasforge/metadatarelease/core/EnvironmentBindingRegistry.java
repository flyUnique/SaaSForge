package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class EnvironmentBindingRegistry {
    private final Map<BindingValue.Kind, EnvironmentBindingResolver> resolvers;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final MetadataOwnerAuthorizationPort authorization;

    public EnvironmentBindingRegistry(Collection<EnvironmentBindingResolver> resolvers, MetadataOwnerAuthorizationPort authorization) {
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        Map<BindingValue.Kind, EnvironmentBindingResolver> indexed = new EnumMap<>(BindingValue.Kind.class);
        for (EnvironmentBindingResolver resolver : Objects.requireNonNull(resolvers, "resolvers must not be null")) {
            Objects.requireNonNull(resolver, "resolver must not be null");
            if (indexed.putIfAbsent(Objects.requireNonNull(resolver.kind(), "kind must not be null"), resolver) != null)
                throw new IllegalArgumentException("DUPLICATE_ENVIRONMENT_BINDING_RESOLVER");
        }
        this.resolvers = Map.copyOf(indexed);
    }

    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        EnvironmentBindingResolver resolver = require(scope, requirement, value);
        ResolvedBinding resolved = Objects.requireNonNull(resolver.resolve(scope, requirement, value), "resolved must not be null");
        if (!value.equals(resolved.value())) throw new IllegalArgumentException("ENVIRONMENT_BINDING_REFERENCE_CHANGED");
        return resolved;
    }

    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        Objects.requireNonNull(binding, "binding must not be null");
        return Objects.requireNonNull(require(scope, requirement, binding.value()).revalidate(scope, requirement, binding),
                "validation must not be null");
    }

    public EnvironmentBindingResolver.BindingCandidatePage candidates(BindingScope scope,
            EnvironmentRequirement requirement, EnvironmentBindingResolver.CandidateQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        EnvironmentBindingResolver resolver = require(scope, requirement, null);
        var page = Objects.requireNonNull(resolver.candidates(scope, requirement, query), "candidate page must not be null");
        var candidates = page.items();
        if ((page.nextOffset() != null && page.nextOffset() <= query.offset()) || candidates.size() > query.limit() || candidates.stream().anyMatch(c -> c.value().kind() != resolver.kind()))
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_CANDIDATE_INVALID");
        return page;
    }

    private EnvironmentBindingResolver require(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("ENVIRONMENT_BINDING_EXTERNAL_CHECK_IN_TRANSACTION");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(requirement, "requirement must not be null");
        if (!json.digest(requirement.contractJson()).equals(requirement.contractDigest()))
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_CONTRACT_DIGEST_MISMATCH");
        BindingValue.Kind kind;
        try { kind = BindingValue.Kind.valueOf(requirement.kind()); }
        catch (IllegalArgumentException exception) { throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_UNAVAILABLE"); }
        if (value != null && kind != value.kind()) throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        EnvironmentBindingResolver resolver = resolvers.get(kind);
        if (resolver == null) throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_UNAVAILABLE");
        authorization.requireAllowed(scope.access().securityContext(), scope.owner(), scope.permission());
        resolver.requiredPermissions().stream().sorted().forEach(permission -> authorization.requireAllowed(
                scope.access().securityContext(), scope.owner(), permission));
        return resolver;
    }
}
