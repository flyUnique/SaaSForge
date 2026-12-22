package io.saasforge.notification.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import io.saasforge.security.SecurityContext;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/** Current authorized provider configuration plus explicitly approved target template/sign/environment references. */
public final class ConfiguredNotificationTemplateReferenceCatalog implements NotificationTemplateReferenceCatalog {
    private static final NativeMetadataOwner GLOBAL = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final NotificationProviderBindingCatalog providers;
    private final NotificationTemplateReferenceProperties properties;
    private final MetadataOwnerAuthorizationPort owners;
    public ConfiguredNotificationTemplateReferenceCatalog(NotificationProviderBindingCatalog providers, NotificationTemplateReferenceProperties properties,
            MetadataOwnerAuthorizationPort owners) {
        this.providers = Objects.requireNonNull(providers); this.properties = Objects.requireNonNull(properties); this.owners = Objects.requireNonNull(owners);
    }
    @Override public Optional<Definition> findExact(SecurityContext original, NativeMetadataOwner owner, ReferenceType type, String schemaDigest, String key) {
        authorize(original, owner, type, schemaDigest);
        return properties.getEntries().stream().filter(entry -> entry.type() == type && entry.schemaDigest().equals(schemaDigest) && entry.key().equals(key))
                .findFirst().flatMap(entry -> definition(original, owner, entry));
    }
    @Override public CandidatePage candidates(SecurityContext original, NativeMetadataOwner owner, ReferenceType type, String schemaDigest, int offset, int limit, String search) {
        authorize(original, owner, type, schemaDigest);
        if (offset < 0 || limit < 1 || limit > 100 || search == null || search.length() > 256 || !search.equals(search.trim()))
            throw new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_PAGE_INVALID");
        var configured = properties.getEntries().stream().filter(entry -> entry.type() == type && entry.schemaDigest().equals(schemaDigest)
                        && (search.isEmpty() || entry.value().contains(search))).sorted(Comparator.comparing(NotificationTemplateReferenceProperties.Entry::value)).toList();
        int from = Math.min(offset, configured.size()); int to = (int) Math.min((long) offset + limit, configured.size());
        var items = configured.subList(from, to).stream().map(entry -> definition(original, owner, entry)).flatMap(Optional::stream).toList();
        return new CandidatePage(items, to < configured.size() ? to : null);
    }
    private Optional<Definition> definition(SecurityContext original, NativeMetadataOwner owner, NotificationTemplateReferenceProperties.Entry entry) {
        return providers.findExact(original, owner, entry.type().channel(), GLOBAL, entry.providerCode(), entry.providerVersion())
                .filter(provider -> provider.owner().equals(GLOBAL) && provider.channel() == entry.type().channel()
                        && provider.code().equals(entry.providerCode()) && provider.version().equals(entry.providerVersion()))
                .map(provider -> new Definition(entry.type(), entry.value(), entry.schemaDigest(), provider,
                        Sha256Digests.framed(entry.type().name(), entry.value(), entry.schemaDigest(), provider.code(), provider.version(), provider.configurationRevision())));
    }
    private void authorize(SecurityContext original, NativeMetadataOwner owner, ReferenceType type, String schemaDigest) {
        if (type == null || type.attachment() || type == ReferenceType.PROVIDER_ROUTE || schemaDigest == null || !schemaDigest.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_INVALID");
        var allowed = owners.requireAllowed(original, owner, "notification:message:read");
        if (allowed == null || !allowed.owner().equals(owner)) throw new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_DENIED");
    }
}
