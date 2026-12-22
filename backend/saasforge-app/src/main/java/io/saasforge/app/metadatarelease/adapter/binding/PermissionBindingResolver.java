package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.iam.application.IamPermissionBindingCatalog;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PermissionBindingResolver implements EnvironmentBindingResolver {
    private final IamPermissionBindingCatalog catalog;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public PermissionBindingResolver(IamPermissionBindingCatalog catalog) { this.catalog = Objects.requireNonNull(catalog); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.PERMISSION; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requireActor(access); Contract contract = contract(requirement);
        var nativePage = catalog.pageVisible(access.appId(), scope.resourceTenantId(), query.offset(), query.limit(), query.search());
        var items = nativePage.stream().filter(d -> scope.allows(d.owner()) && compatible(d, contract)).map(d -> new BindingCandidate(
                new BindingValue.PermissionReference(kind(), d.owner(), d.code()), d.code(), revision(d))).toList();
        return new BindingCandidatePage(items, nativePage.size() == query.limit() ? Math.addExact(query.offset(), nativePage.size()) : null);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requireActor(access);
        if (!(value instanceof BindingValue.PermissionReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!scope.allows(reference.owner())) throw new IllegalArgumentException("RELEASE_TARGET_PERMISSION_OWNER_INVALID");
        var definition = catalog.findExact(reference.owner(), reference.code()).filter(d -> d.owner().equals(reference.owner())
                && d.code().equals(reference.code()) && compatible(d, contract(requirement))).orElseThrow(PermissionBindingResolver::unavailable);
        String revision = revision(definition);
        return new ResolvedBinding(value, revision, json.digestValue(Map.of("permissionId", definition.id().toString(), "revision", revision)));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_PERMISSION_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_PERMISSION_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_PERMISSION_UNAVAILABLE"));
        }
    }

    private String revision(IamPermissionBindingCatalog.Definition definition) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("scope", definition.owner().scope()); facts.put("appId", definition.owner().appId() == null ? null : definition.owner().appId().toString());
        facts.put("tenantId", definition.owner().tenantId() == null ? null : definition.owner().tenantId().toString());
        facts.put("id", definition.id().toString()); facts.put("code", definition.code()); facts.put("resource", definition.resourceCode());
        facts.put("action", definition.actionCode()); facts.put("type", definition.permissionType()); facts.put("status", definition.status());
        facts.put("apiKeyEnabled", definition.apiKeyEnabled()); facts.put("apiKeyRisk", definition.apiKeyRiskLevel());
        facts.put("updatedAt", definition.updatedAt().toString());
        return json.digestValue(facts);
    }
    private static Contract contract(EnvironmentRequirement requirement) {
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "resourceCode", "actionCode", "permissionType"));
        return new Contract(BindingContracts.text(contract, "resourceCode"), BindingContracts.text(contract, "actionCode"),
                io.saasforge.iam.core.access.IamPermissionType.valueOf(BindingContracts.text(contract, "permissionType")).name());
    }
    private static boolean compatible(IamPermissionBindingCatalog.Definition definition, Contract contract) {
        return "ACTIVE".equals(definition.status()) && definition.resourceCode().equals(contract.resource())
                && definition.actionCode().equals(contract.action()) && definition.permissionType().equals(contract.type());
    }
    private static void requireActor(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER) throw new IllegalArgumentException("RELEASE_TARGET_PERMISSION_DENIED");
    }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("RELEASE_TARGET_PERMISSION_UNAVAILABLE"); }
    private record Contract(String resource, String action, String type) { }
}
