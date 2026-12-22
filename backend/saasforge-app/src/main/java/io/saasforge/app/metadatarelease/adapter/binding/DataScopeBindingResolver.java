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
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Binds registered scope semantics, not tenant grants or source-side binding IDs. */
public final class DataScopeBindingResolver implements EnvironmentBindingResolver {
    private static final NativeMetadataOwner OWNER = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization;
    public DataScopeBindingResolver(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization) {
        this.authorization = java.util.Objects.requireNonNull(authorization, "authorization");
    }
    @Override public Set<String> requiredPermissions() { return Set.of("iam:role:read"); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.DATA_SCOPE; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        var available = contract.types().stream().filter(t -> authorization.hasDataScope(access.securityContext(), scope.owner(), contract.resource(), t)
                        && (query.search().isEmpty() || t.name().contains(query.search()))).sorted(Comparator.comparing(Enum::name))
                .map(t -> new BindingCandidate(new BindingValue.PermissionReference(kind(), OWNER, t.name()), t.name(), revision(contract, t))).toList();
        return BindingCandidatePage.slice(available, query);
    }
    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        if (!(value instanceof BindingValue.PermissionReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!reference.owner().equals(OWNER)) throw new IllegalArgumentException("RELEASE_TARGET_DATA_SCOPE_OWNER_INVALID");
        DataScopeType type = DataScopeType.valueOf(reference.code());
        if (!contract.types().contains(type) || !authorization.hasDataScope(access.securityContext(), scope.owner(), contract.resource(), type))
            throw new IllegalArgumentException("RELEASE_TARGET_DATA_SCOPE_DENIED");
        String revision = revision(contract, type);
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("appId", access.appId().toString(),
                "tenantId", access.operationTenantId().toString(), "semantics", revision)));
    }
    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_DATA_SCOPE_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_DATA_SCOPE_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_DATA_SCOPE_UNAVAILABLE"));
        }
    }
    private Contract contract(ReleaseAccess access, EnvironmentRequirement requirement) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("iam:role:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_DATA_SCOPE_DENIED");
        var node = BindingContracts.read(requirement, Set.of("schemaVersion", "resourceCode", "allowedScopeTypes"));
        Set<DataScopeType> types = BindingContracts.enums(node, "allowedScopeTypes", DataScopeType.class);
        if (types.isEmpty()) throw BindingContracts.invalid();
        return new Contract(BindingContracts.text(node, "resourceCode"), types);
    }
    private String revision(Contract contract, DataScopeType type) {
        return json.digestValue(Map.of("schemaVersion", 1, "resource", contract.resource(), "scopeType", type.name()));
    }
    private record Contract(String resource, Set<DataScopeType> types) { }
}
