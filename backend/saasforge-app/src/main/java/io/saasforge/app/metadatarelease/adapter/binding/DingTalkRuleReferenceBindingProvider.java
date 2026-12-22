package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Group identities bind to native target-owned enabled accounts, distinct from the global runtime routing protocol. */
public final class DingTalkRuleReferenceBindingProvider implements NativeBusinessReferenceBindingProvider {
    private final NotificationProviderBindingCatalog catalog;
    private final MetadataOwnerAuthorizationPort owners;
    private final PortableArtifactJson json;
    public DingTalkRuleReferenceBindingProvider(NotificationProviderBindingCatalog catalog,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json) {
        this.catalog = Objects.requireNonNull(catalog);
        this.owners = Objects.requireNonNull(owners); this.json = Objects.requireNonNull(json);
    }
    @Override public String namespace() { return "notification.rule.recipient.DINGTALK_GROUP"; }
    @Override public CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        schema(scope, requirement);
        var page = catalog.candidates(scope.access().securityContext(), scope.owner(), MessageChannel.DINGTALK, query.offset(), query.limit(), query.search());
        if (page.items().size() > query.limit()) throw BindingContracts.invalid();
        var values = page.items().stream().filter(value -> value.owner().equals(scope.owner())).map(value -> resolve(scope, requirement, value.code()))
                .flatMap(Optional::stream).toList();
        return new CandidatePage(values, page.nextOffset());
    }
    @Override public Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String targetKey) {
        String schema = schema(scope, requirement);
        if (targetKey == null || targetKey.isBlank() || targetKey.length() > 256 || !targetKey.equals(targetKey.trim())) return Optional.empty();
        return catalog.findCurrentDingTalkGroup(scope.access().securityContext(), scope.owner(), targetKey).map(group -> {
            var definition = group.definition();
            if (!definition.owner().equals(scope.owner()) || !definition.code().equals(targetKey)
                    || definition.channel() != MessageChannel.DINGTALK) throw BindingContracts.invalid();
            String evidence = json.digestValue(Map.of("owner", scope.owner(), "code", definition.code(), "version", definition.version(),
                    "configurationRevision", definition.configurationRevision(),
                    "formats", definition.supportedFormats().stream().map(Enum::name).sorted().toList()));
            return new TargetReference(targetKey, group.accountName(), schema, definition.configurationRevision(), evidence);
        });
    }
    @Override public JsonNode nativeValue(BindingScope scope, EnvironmentRequirement requirement, String targetKey, String nativeContractJson) {
        if (!schema(scope, requirement).equals(json.digest(nativeContractJson)) || resolve(scope, requirement, targetKey).isEmpty()) throw BindingContracts.invalid();
        try {
            var contract = JsonContractSupport.strictMapper().readTree(nativeContractJson);
            var value = JsonContractSupport.strictMapper().createObjectNode().put("recipientType", "DINGTALK_GROUP").put("recipientId", targetKey);
            value.set("channels", contract.get("channels")); return value;
        } catch (tools.jackson.core.JacksonException failure) { throw BindingContracts.invalid(); }
    }
    private String schema(BindingScope scope, EnvironmentRequirement requirement) {
        if (!scope.owner().scope().equals(MetadataScope.TENANT)) throw BindingContracts.invalid();
        for (var permission : List.of(scope.permission(), "notification:message:read")) {
            var allowed = owners.requireAllowed(scope.access().securityContext(), scope.owner(), permission);
            if (allowed == null || !allowed.owner().equals(scope.owner())) throw BindingContracts.invalid();
        }
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "namespace", "schemaDigest"));
        if (!requirement.kind().equals("BUSINESS_REFERENCE") || !namespace().equals(BindingContracts.text(contract, "namespace"))) throw BindingContracts.invalid();
        String schema = BindingContracts.digest(contract, "schemaDigest");
        if (!List.of(json.digestValue(Map.of("recipientType", "DINGTALK_GROUP", "channels", List.of("DINGTALK"))),
                json.digestValue(Map.of("recipientType", "DINGTALK_GROUP", "channels", List.of()))).contains(schema)) throw BindingContracts.invalid();
        return schema;
    }
}
