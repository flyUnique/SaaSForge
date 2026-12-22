package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.StringNode;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.port.IamOwnedReferenceRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Exact native IAM identity projections; APP resources cannot borrow the operator's tenant. */
public final class IamRuleReferenceBindingProvider implements NativeBusinessReferenceBindingProvider {
    public enum Mode {
        USER_SELECTOR("userIds", IamOwnedReferenceRepository.Kind.USER), ROLE_SELECTOR("roleIds", IamOwnedReferenceRepository.Kind.ROLE),
        ORG_SELECTOR("orgIds", IamOwnedReferenceRepository.Kind.ORGANIZATION), SYS_USER(null, IamOwnedReferenceRepository.Kind.USER);
        private final String selector;
        private final IamOwnedReferenceRepository.Kind kind;
        Mode(String selector, IamOwnedReferenceRepository.Kind kind) { this.selector = selector; this.kind = kind; }
        public String selector() { return selector; }
    }
    private final IamOwnedReferenceRepository repository;
    private final MetadataOwnerAuthorizationPort owners;
    private final PortableArtifactJson json;
    private final Mode mode;
    public IamRuleReferenceBindingProvider(IamOwnedReferenceRepository repository, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json, Mode mode) {
        this.repository = Objects.requireNonNull(repository); this.owners = Objects.requireNonNull(owners); this.json = Objects.requireNonNull(json); this.mode = Objects.requireNonNull(mode);
    }
    @Override public String namespace() { return mode == Mode.SYS_USER ? "notification.rule.recipient.SYS_USER" : "notification.rule.iam." + mode.selector; }
    @Override public CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        String schema = schema(scope, requirement);
        var page = repository.page(new IamOwnedReferenceRepository.Query(scope.owner(), mode.kind, query.offset(), query.limit(), query.search()));
        return new CandidatePage(page.items().stream().map(value -> target(scope, value, schema)).toList(), page.nextOffset());
    }
    @Override public Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String targetKey) {
        String schema = schema(scope, requirement);
        var id = id(targetKey); if (id == null) return Optional.empty();
        return repository.find(scope.owner(), mode.kind, id).map(value -> target(scope, value, schema));
    }
    @Override public JsonNode nativeValue(BindingScope scope, EnvironmentRequirement requirement, String targetKey, String nativeContract) {
        String schema = schema(scope, requirement);
        if (!json.digest(nativeContract).equals(schema) || resolve(scope, requirement, targetKey).isEmpty()) throw BindingContracts.invalid();
        if (mode != Mode.SYS_USER) return StringNode.valueOf(targetKey);
        try {
            var contract = JsonContractSupport.strictMapper().readTree(nativeContract);
            var value = JsonContractSupport.strictMapper().createObjectNode().put("recipientType", "SYS_USER").put("recipientId", targetKey);
            value.set("channels", contract.get("channels")); return value;
        } catch (tools.jackson.core.JacksonException failure) { throw BindingContracts.invalid(); }
    }
    private String schema(BindingScope scope, EnvironmentRequirement requirement) {
        if (!scope.owner().scope().equals(MetadataScope.TENANT)) throw BindingContracts.invalid();
        var allowed = owners.requireAllowed(scope.access().securityContext(), scope.owner(), scope.permission());
        if (allowed == null || !allowed.owner().equals(scope.owner())) throw BindingContracts.invalid();
        var notification = owners.requireAllowed(scope.access().securityContext(), scope.owner(), "notification:message:read");
        if (notification == null || !notification.owner().equals(scope.owner())) throw BindingContracts.invalid();
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "namespace", "schemaDigest"));
        if (!requirement.kind().equals("BUSINESS_REFERENCE") || !namespace().equals(BindingContracts.text(contract, "namespace"))) throw BindingContracts.invalid();
        String schema = BindingContracts.digest(contract, "schemaDigest");
        var supported = mode == Mode.SYS_USER
                ? List.of(json.digestValue(Map.of("recipientType", "SYS_USER", "channels", List.of("INBOX"))), json.digestValue(Map.of("recipientType", "SYS_USER", "channels", List.of())))
                : List.of(json.digestValue(Map.of("selector", mode.selector)));
        if (!supported.contains(schema)) throw BindingContracts.invalid();
        return schema;
    }
    private TargetReference target(BindingScope scope, IamOwnedReferenceRepository.Reference value, String schema) {
        String evidence = json.digestValue(Map.of("owner", scope.owner(), "kind", mode.kind.name(), "id", value.id().toString(), "code", value.code(),
                "modifiedAt", value.modifiedAt().toString(), "membershipModifiedAt", value.membershipModifiedAt().toString(), "appRevision", value.appRevision()));
        return new TargetReference(value.id().toString(), value.label(), schema, evidence, evidence);
    }
    private static Long id(String value) {
        try { if (value == null || !value.matches("[1-9][0-9]{0,18}")) return null; return Long.parseLong(value); }
        catch (NumberFormatException failure) { return null; }
    }
}
