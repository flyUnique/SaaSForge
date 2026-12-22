package io.saasforge.notification.port;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Explicit deployment-approved provider values; this catalog never copies source values or probes external providers. */
public interface NotificationTemplateReferenceCatalog {
    Optional<Definition> findExact(SecurityContext original, NativeMetadataOwner owner, ReferenceType type, String schemaDigest, String key);
    CandidatePage candidates(SecurityContext original, NativeMetadataOwner owner, ReferenceType type, String schemaDigest, int offset, int limit, String search);
    record Definition(ReferenceType type, String value, String schemaDigest, NotificationProviderBindingCatalog.Definition provider, String configurationRevision) {
        public Definition {
            Objects.requireNonNull(type); Objects.requireNonNull(provider);
            if (type.attachment() || type == ReferenceType.PROVIDER_ROUTE || value == null || value.isBlank() || value.length() > type.maximumLength()
                    || schemaDigest == null || !schemaDigest.matches("[0-9a-f]{64}")
                    || configurationRevision == null || !configurationRevision.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_INVALID");
        }
        public String key() { return referenceKey(type, value, schemaDigest, provider.code(), provider.version()); }
        public String label() { return type.name() + ": " + value.substring(0, Math.min(value.length(), 200)); }
    }
    record CandidatePage(List<Definition> items, Integer nextOffset) {
        public CandidatePage { items = List.copyOf(items); if (items.size() > 100 || nextOffset != null && nextOffset <= 0) throw new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_PAGE_INVALID"); }
    }
    static String referenceKey(ReferenceType type, String value, String schemaDigest, String providerCode, String providerVersion) {
        return io.saasforge.common.crypto.Sha256Digests.framed(type.name(), value, schemaDigest, providerCode, providerVersion);
    }
}
