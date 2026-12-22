package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;


import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContentHasher;
import io.saasforge.agent.core.definition.AgentReleaseSnapshot;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Genuine target native versions, fresh owning permissions and complete native revision evidence. */
public final class AgentNativeVersionBindingResolver implements EnvironmentBindingResolver {
    private record Fact(Long id, NativeMetadataOwner owner, String code, int ordinal, String digest) { }
    private record Page(List<Fact> facts, int examined) { }
    private interface Reader {
        Fact exact(MetadataOwner scope, String code, int ordinal);
        Page page(MetadataOwner scope, String code, int offset, int limit);
    }
    private final BindingValue.Kind kind;
    private final String permission;
    private final Reader reader;
    private final MetadataOwnerAuthorizationPort authority;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private AgentNativeVersionBindingResolver(BindingValue.Kind kind, String permission, Reader reader, MetadataOwnerAuthorizationPort authority) {
        this.kind = kind; this.permission = permission; this.reader = reader; this.authority = Objects.requireNonNull(authority);
    }
    public static AgentNativeVersionBindingResolver release(AgentDefinitionRepository roots, AgentReleaseRepository versions, MetadataOwnerAuthorizationPort authority) {
        Objects.requireNonNull(roots); Objects.requireNonNull(versions);
        return new AgentNativeVersionBindingResolver(BindingValue.Kind.AGENT_RELEASE, "agent:definition:read", new Reader() {
            public Fact exact(MetadataOwner scope, String code, int ordinal) {
                var root = roots.findExactByCode(scope, code).filter(row -> row.status() == AgentDefinitionStatus.ACTIVE).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                var row = versions.findVisibleByDefinitionAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), root.id(), ordinal).filter(value -> value.scope().equals(scope)).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                return fact(root, row);
            }
            public Page page(MetadataOwner scope, String code, int offset, int limit) {
                var root = roots.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), code).filter(row -> row.status() == AgentDefinitionStatus.ACTIVE).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                var rows = versions.pageExactHistory(root.scope(), root.id(), offset, limit);
                return new Page(rows.stream().filter(row -> row.status() == AgentReleaseStatus.ACTIVE).map(row -> fact(root, row)).toList(), rows.size());
            }
            private Fact fact(io.saasforge.agent.core.definition.AgentDefinition root, AgentRelease row) {
                if (row.status() != AgentReleaseStatus.ACTIVE || !root.scope().equals(row.scope()) || !root.id().equals(row.definitionId())
                        || !row.contentHash().equals(AgentReleaseContentHasher.sha256Hex(row.content(), row.capabilityBindings(), row.skillBindings()))) throw invalid();
                return new Fact(row.id(), owner(row.scope()), root.code(), row.releaseNo(), AgentCanonicalJson.sha256Value(List.of(root, AgentReleaseSnapshot.from(row))));
            }
        }, authority);
    }
    public static AgentNativeVersionBindingResolver capability(AgentCapabilityRepository roots, AgentCapabilityDeploymentPort deployment, MetadataOwnerAuthorizationPort authority) {
        Objects.requireNonNull(roots); Objects.requireNonNull(deployment);
        return new AgentNativeVersionBindingResolver(BindingValue.Kind.AGENT_CAPABILITY, "agent:capability:read", new Reader() {
            public Fact exact(MetadataOwner scope, String code, int ordinal) {
                var root = roots.findExactByCode(scope, code).filter(row -> row.status() == AgentCapabilityStatus.ACTIVE).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                var row = roots.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), AgentCapabilityRef.of(code, ordinal)).filter(value -> value.scope().equals(scope)).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                return fact(root, row);
            }
            public Page page(MetadataOwner scope, String code, int offset, int limit) {
                var root = roots.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), code).filter(row -> row.status() == AgentCapabilityStatus.ACTIVE).orElseThrow(AgentNativeVersionBindingResolver::invalid);
                var rows = roots.pageExactHistory(root.scope(), root.id(), offset, limit);
                return new Page(rows.stream().filter(row -> row.status() == AgentCapabilityVersionStatus.ACTIVE).map(row -> fact(root, row)).toList(), rows.size());
            }
            private Fact fact(io.saasforge.agent.core.capability.AgentCapability root, AgentCapabilityVersion row) {
                if (row.status() != AgentCapabilityVersionStatus.ACTIVE || !root.scope().equals(row.scope()) || !root.id().equals(row.capabilityId()) || !root.code().equals(row.ref().capabilityCode())) throw invalid();
                deployment.verifyNativeVersion(row);
                return new Fact(row.id(), owner(row.scope()), root.code(), row.ref().capabilityVersion(), AgentCanonicalJson.sha256Value(List.of(root, row)));
            }
        }, authority);
    }
    public BindingValue.Kind kind() { return kind; }
    public Set<String> requiredPermissions() { return Set.of(permission); }
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var code = contract(scope, requirement);
        requireOwner(scope, scope.owner());
        if (!query.search().isEmpty() && !code.contains(query.search())) return new BindingCandidatePage(List.of(), null);
        var page = reader.page(nativeScope(scope.owner()), code, query.offset(), query.limit());
        var items = page.facts().stream().map(fact -> {
            requireOwner(scope, fact.owner());
            return new BindingCandidate(new BindingValue.CodeReference(kind, fact.owner(), fact.code(), Integer.toString(fact.ordinal())), fact.code() + " / " + fact.ordinal(), fact.digest());
        }).toList();
        return new BindingCandidatePage(items, page.examined() < query.limit() ? null : Math.addExact(query.offset(), page.examined()));
    }
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var fact = fact(scope, requirement, value);
        return new ResolvedBinding(value, fact.digest(), json.digestValue(List.of(scope.owner(), fact.owner(), fact.id(), fact.digest())));
    }
    public Long resolveVersionId(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) { return fact(scope, requirement, value).id(); }
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding selected) {
        try { var current = resolve(scope, requirement, selected.value()); if (current.equals(selected)) return new ValidationReport(List.of(), current.targetEvidenceDigest()); }
        catch (RuntimeException unavailable) { /* Current owning facts must match the admitted binding. */ }
        return new ValidationReport(List.of(new ValidationIssue("AGENT_NATIVE_BINDING_UNAVAILABLE", kind.name(), "$.binding")), json.digestValue("UNAVAILABLE"));
    }
    private Fact fact(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        String code = contract(scope, requirement);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind || !reference.code().equals(code)) throw invalid();
        requireOwner(scope, reference.owner());
        return reader.exact(nativeScope(reference.owner()), code, ordinal(reference.version()));
    }
    private String contract(BindingScope scope, EnvironmentRequirement requirement) {
        if (!requirement.kind().equals(kind.name()) || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw invalid();
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "targetKind", "logicalCode", "sourceVersion"));
        if (!BindingContracts.text(contract, "targetKind").equals(kind == BindingValue.Kind.AGENT_RELEASE ? "AGENT_RELEASE" : "CAPABILITY")
                || !contract.path("sourceVersion").isIntegralNumber() || !contract.path("sourceVersion").canConvertToInt() || contract.path("sourceVersion").intValue() < 1) throw invalid();
        return BindingContracts.text(contract, "logicalCode");
    }
    private void requireOwner(BindingScope scope, NativeMetadataOwner target) {
        if (!Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(target.scope()) || !scope.allows(target)) throw invalid();
        authority.requireAllowed(scope.access().securityContext(), target, permission);
    }
    private static NativeMetadataOwner owner(MetadataOwner scope) { return new NativeMetadataOwner(scope.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, scope.appId(), scope.tenantId()); }
    private static MetadataOwner nativeScope(NativeMetadataOwner owner) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); }
    private static int ordinal(String value) { if (!value.matches("[1-9][0-9]{0,9}")) throw invalid(); try { return Integer.parseInt(value); } catch (NumberFormatException failure) { throw invalid(); } }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_NATIVE_BINDING_INVALID"); }
}
