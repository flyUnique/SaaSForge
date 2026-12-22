package io.saasforge.app.metadatarelease.adapter.binding;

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
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationProviderBindingCatalog.Definition;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.MessageProviderRoutingMode;
import io.saasforge.security.PrincipalType;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MessageProviderBindingResolver implements EnvironmentBindingResolver {
    private final NotificationProviderBindingCatalog catalog;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public MessageProviderBindingResolver(NotificationProviderBindingCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
    }
    @Override public Set<String> requiredPermissions() { return Set.of("notification:message:read"); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.MESSAGE_PROVIDER; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        var page = catalog.candidates(access.securityContext(), scope.owner(), contract.channel(), query.offset(), query.limit(), query.search());
        var items = page.items().stream().filter(d -> scope.allows(d.owner()) && compatible(d, contract))
                .map(d -> new BindingCandidate(new BindingValue.CodeReference(kind(), d.owner(), d.code(), d.version()),
                        d.code(), d.configurationRevision())).toList();
        return new BindingCandidatePage(items, page.nextOffset());
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        Contract contract = contract(access, requirement);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind())
            throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        if (!scope.allows(reference.owner())) throw new IllegalArgumentException("RELEASE_TARGET_MESSAGE_PROVIDER_OWNER_INVALID");
        Definition target = catalog.findExact(access.securityContext(), scope.owner(), contract.channel(), reference.owner(), reference.code(), reference.version())
                .filter(d -> d.owner().equals(reference.owner()) && d.code().equals(reference.code()) && d.version().equals(reference.version()))
                .filter(d -> compatible(d, contract)).orElseThrow(() -> new IllegalArgumentException("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE"));
        return new ResolvedBinding(value, target.configurationRevision(), json.digestValue(Map.of("appId", access.appId().toString(),
                "owner", scope.owner(), "value", value, "revision", target.configurationRevision(),
                "formats", target.supportedFormats().stream().map(Enum::name).sorted().toList(),
                "sendModes", target.supportedSendModes().stream().map(Enum::name).sorted().toList())));
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            ResolvedBinding current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_MESSAGE_PROVIDER_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_MESSAGE_PROVIDER_UNAVAILABLE"));
        }
    }
    private static Contract contract(ReleaseAccess access, EnvironmentRequirement requirement) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("notification:message:read"))
            throw new IllegalArgumentException("RELEASE_TARGET_MESSAGE_PROVIDER_DENIED");
        var value = BindingContracts.read(requirement, Set.of("schemaVersion", "channel", "contentFormat", "providerSendMode", "routingMode"));
        MessageChannel channel = MessageChannel.valueOf(BindingContracts.text(value, "channel"));
        MessageContentFormat format = MessageContentFormat.valueOf(BindingContracts.text(value, "contentFormat"));
        SmsProviderSendMode mode = channel == MessageChannel.SMS
                ? SmsProviderSendMode.valueOf(BindingContracts.text(value, "providerSendMode")) : null;
        if (channel != MessageChannel.SMS && !value.path("providerSendMode").isNull()) throw BindingContracts.invalid();
        MessageProviderRoutingMode routing = channel == MessageChannel.DINGTALK
                ? MessageProviderRoutingMode.valueOf(BindingContracts.text(value, "routingMode")) : null;
        if (channel != MessageChannel.DINGTALK && !value.path("routingMode").isNull()) throw BindingContracts.invalid();
        return new Contract(channel, format, mode, routing);
    }
    private static boolean compatible(Definition definition, Contract contract) {
        return definition.channel() == contract.channel() && definition.supportedFormats().contains(contract.format())
                && (contract.sendMode() == null || definition.supportedSendModes().contains(contract.sendMode()))
                && (contract.routingMode() == null || definition.owner().scope().equals(
                        contract.routingMode() == MessageProviderRoutingMode.RUNTIME_GROUP ? io.saasforge.metadata.MetadataScope.GLOBAL : io.saasforge.metadata.MetadataScope.TENANT));
    }
    private record Contract(MessageChannel channel, MessageContentFormat format, SmsProviderSendMode sendMode, MessageProviderRoutingMode routingMode) { }
}
