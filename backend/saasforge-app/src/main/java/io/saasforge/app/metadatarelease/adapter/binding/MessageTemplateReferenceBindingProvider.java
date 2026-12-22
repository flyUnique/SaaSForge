package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.app.metadatarelease.adapter.MessageTemplateReleaseContracts;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Registered notification-owned namespace; target values come only from the current native catalog. */
public final class MessageTemplateReferenceBindingProvider implements BusinessReferenceBindingProvider {
    private final ReferenceType type;
    private final NotificationTemplateReferenceCatalog catalog;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public MessageTemplateReferenceBindingProvider(ReferenceType type, NotificationTemplateReferenceCatalog catalog) {
        this.type = Objects.requireNonNull(type); this.catalog = Objects.requireNonNull(catalog);
        if (type.attachment() || type == ReferenceType.PROVIDER_ROUTE) throw BindingContracts.invalid();
    }
    @Override public String namespace() { return MessageTemplateReleaseContracts.namespace(type); }
    @Override public CandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, EnvironmentBindingResolver.CandidateQuery query) {
        var schema = schema(requirement);
        var page = catalog.candidates(scope.access().securityContext(), scope.owner(), type, schema, query.offset(), query.limit(), query.search());
        if (page.items().size() > query.limit() || page.nextOffset() != null && page.nextOffset() <= query.offset()) throw BindingContracts.invalid();
        return new CandidatePage(page.items().stream().map(target -> reference(target, schema)).toList(), page.nextOffset());
    }
    @Override public Optional<TargetReference> resolve(BindingScope scope, EnvironmentRequirement requirement, String targetKey) {
        var schema = schema(requirement);
        return catalog.findExact(scope.access().securityContext(), scope.owner(), type, schema, targetKey).map(target -> {
            if (!target.key().equals(targetKey)) throw BindingContracts.invalid();
            return reference(target, schema);
        });
    }
    private TargetReference reference(NotificationTemplateReferenceCatalog.Definition target, String schema) {
        if (target.type() != type || !target.schemaDigest().equals(schema)) throw BindingContracts.invalid();
        var provider = target.provider();
        var evidence = java.util.Map.of("type", target.type().name(), "value", target.value(), "schemaDigest", schema,
                "configurationRevision", target.configurationRevision(), "provider", java.util.Map.of("owner", provider.owner(), "channel", provider.channel(),
                        "code", provider.code(), "version", provider.version(), "configurationRevision", provider.configurationRevision(),
                        "supportedFormats", provider.supportedFormats().stream().map(Enum::name).sorted().toList(),
                        "supportedSendModes", provider.supportedSendModes().stream().map(Enum::name).sorted().toList()));
        return new TargetReference(target.key(), target.label(), schema, target.configurationRevision(), json.digestValue(evidence));
    }
    private String schema(EnvironmentRequirement requirement) {
        if (!requirement.kind().equals("BUSINESS_REFERENCE") || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw BindingContracts.invalid();
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "namespace", "schemaDigest"));
        if (!namespace().equals(BindingContracts.text(contract, "namespace"))) throw BindingContracts.invalid();
        return BindingContracts.digest(contract, "schemaDigest");
    }
}
