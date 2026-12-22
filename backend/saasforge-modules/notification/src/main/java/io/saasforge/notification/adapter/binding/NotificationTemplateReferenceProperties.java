package io.saasforge.notification.adapter.binding;

import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Safe target references and exact portable contract digests, configured independently in each deployment. */
@ConfigurationProperties(prefix = "saasforge.notification.template-references")
public final class NotificationTemplateReferenceProperties {
    public record Entry(ReferenceType type, String value, String schemaDigest, String providerCode, String providerVersion) {
        public Entry {
            Objects.requireNonNull(type);
            if (type.attachment() || type == ReferenceType.PROVIDER_ROUTE || schemaDigest == null || !schemaDigest.matches("[0-9a-f]{64}")) throw invalid();
            checked(value, type.maximumLength()); checked(providerCode, 256); checked(providerVersion, 256);
            if (type == ReferenceType.NAVIGATION_PATH && (!value.startsWith("/") || value.startsWith("//"))) throw invalid();
        }
        public String key() { return io.saasforge.notification.port.NotificationTemplateReferenceCatalog.referenceKey(type, value, schemaDigest, providerCode, providerVersion); }
    }
    private List<Entry> entries = List.of();
    public List<Entry> getEntries() {
        if (entries.size() > 1000) throw invalid();
        var seen = new HashSet<String>();
        for (var entry : entries) {
            Objects.requireNonNull(entry);
            if (!seen.add(entry.key())) throw invalid();
        }
        return List.copyOf(entries);
    }
    public void setEntries(List<Entry> entries) { this.entries = List.copyOf(entries); }
    private static void checked(String value, int maximum) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > maximum || value.chars().anyMatch(Character::isISOControl)) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_TEMPLATE_TARGET_REFERENCE_CONFIGURATION_INVALID"); }
}
