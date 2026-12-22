package io.saasforge.notification.adapter.channel.email;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.notification.email")
public class EmailChannelProperties {

    private boolean enabled;
    private String providerCode = "netease-enterprise-smtp";
    private String host = "smtphz.qiye.163.com";
    private int port = 994;
    private String username;
    private String password;
    private Long connectionId;
    private long connectionRevision = 1;
    private io.saasforge.metadata.MetadataScope ownerScope;
    private Long ownerAppId;
    private String fromAddress = "notification@saasforge.example";
    private String fromName = "SaaSForge";
    private String recipientAddress = "notification@example.invalid";
    private Map<String, String> recipientAddresses = new LinkedHashMap<>();
    private boolean sslEnabled = true;
    private boolean startTlsEnabled;
    private boolean authEnabled = true;
    private boolean htmlEnabled = true;
    private int maxAttachmentCount = 10;
    private long maxAttachmentTotalBytes = 15L * 1024 * 1024;
    private Set<String> allowedAttachmentContentTypes = new LinkedHashSet<>(Set.of(
            "application/pdf",
            "image/png",
            "image/jpeg",
            "text/plain",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/zip"
    ));
    private Duration connectionTimeout = Duration.ofSeconds(10);
    private Duration readTimeout = Duration.ofSeconds(10);
    private Duration writeTimeout = Duration.ofSeconds(10);

    public void validate() {
        requireText(providerCode, "email providerCode must not be blank");
        requireText(host, "email host must not be blank");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("email port must be between 1 and 65535");
        }
        if (hasLegacyMaterial()) {
            throw new IllegalStateException("SMTP_LEGACY_AUTHENTICATION_CONFIGURED");
        }
        if (authEnabled) {
            SmtpConnection.from(this);
        }
        requireText(fromAddress, "email fromAddress must not be blank");
        requireText(recipientAddress, "email recipientAddress must not be blank");
        if (maxAttachmentCount < 0) {
            throw new IllegalArgumentException("email maxAttachmentCount must not be negative");
        }
        if (maxAttachmentTotalBytes < 1) {
            throw new IllegalArgumentException("email maxAttachmentTotalBytes must be positive");
        }
        if (allowedAttachmentContentTypes == null) {
            throw new IllegalArgumentException("email allowedAttachmentContentTypes must not be null");
        }
        for (String contentType : allowedAttachmentContentTypes) {
            requireText(contentType, "email allowedAttachmentContentTypes must not contain blank values");
        }
        requireDuration(connectionTimeout, "email connectionTimeout must be positive");
        requireDuration(readTimeout, "email readTimeout must be positive");
        requireDuration(writeTimeout, "email writeTimeout must be positive");
    }

    public String resolveRecipientAddress(String recipientId, String recipientAddressHash) {
        String configuredAddress = resolveConfiguredRecipientAddress(recipientId, recipientAddressHash);
        return configuredAddress == null ? recipientAddress : configuredAddress;
    }

    public String resolveConfiguredRecipientAddress(String recipientId, String recipientAddressHash) {
        if (recipientId != null && recipientAddresses.containsKey(recipientId)) {
            return recipientAddresses.get(recipientId);
        }
        if (recipientAddressHash != null && recipientAddresses.containsKey(recipientAddressHash)) {
            return recipientAddresses.get(recipientAddressHash);
        }
        return null;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireDuration(Duration value, String message) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(message);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public boolean hasLegacyMaterial() {
        return username != null && !username.isBlank() || password != null && !password.isBlank();
    }

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long connectionId) { this.connectionId = connectionId; }

    public long getConnectionRevision() { return connectionRevision; }
    public void setConnectionRevision(long connectionRevision) { this.connectionRevision = connectionRevision; }

    public io.saasforge.metadata.MetadataScope getOwnerScope() { return ownerScope; }
    public void setOwnerScope(io.saasforge.metadata.MetadataScope ownerScope) { this.ownerScope = ownerScope; }

    public Long getOwnerAppId() { return ownerAppId; }
    public void setOwnerAppId(Long ownerAppId) { this.ownerAppId = ownerAppId; }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public void setFromAddress(String fromAddress) {
        this.fromAddress = fromAddress;
    }

    public String getFromName() {
        return fromName;
    }

    public void setFromName(String fromName) {
        this.fromName = fromName;
    }

    public String getRecipientAddress() {
        return recipientAddress;
    }

    public void setRecipientAddress(String recipientAddress) {
        this.recipientAddress = recipientAddress;
    }

    public Map<String, String> getRecipientAddresses() {
        return recipientAddresses;
    }

    public void setRecipientAddresses(Map<String, String> recipientAddresses) {
        this.recipientAddresses = recipientAddresses == null ? new LinkedHashMap<>() : new LinkedHashMap<>(recipientAddresses);
    }

    public boolean isSslEnabled() {
        return sslEnabled;
    }

    public void setSslEnabled(boolean sslEnabled) {
        this.sslEnabled = sslEnabled;
    }

    public boolean isStartTlsEnabled() {
        return startTlsEnabled;
    }

    public void setStartTlsEnabled(boolean startTlsEnabled) {
        this.startTlsEnabled = startTlsEnabled;
    }

    public boolean isAuthEnabled() {
        return authEnabled;
    }

    public void setAuthEnabled(boolean authEnabled) {
        this.authEnabled = authEnabled;
    }

    public boolean isHtmlEnabled() {
        return htmlEnabled;
    }

    public void setHtmlEnabled(boolean htmlEnabled) {
        this.htmlEnabled = htmlEnabled;
    }

    public int getMaxAttachmentCount() {
        return maxAttachmentCount;
    }

    public void setMaxAttachmentCount(int maxAttachmentCount) {
        this.maxAttachmentCount = maxAttachmentCount;
    }

    public long getMaxAttachmentTotalBytes() {
        return maxAttachmentTotalBytes;
    }

    public void setMaxAttachmentTotalBytes(long maxAttachmentTotalBytes) {
        this.maxAttachmentTotalBytes = maxAttachmentTotalBytes;
    }

    public Set<String> getAllowedAttachmentContentTypes() {
        return Set.copyOf(allowedAttachmentContentTypes);
    }

    public void setAllowedAttachmentContentTypes(Collection<String> allowedAttachmentContentTypes) {
        this.allowedAttachmentContentTypes = normalizeContentTypes(allowedAttachmentContentTypes);
    }

    public Duration getConnectionTimeout() {
        return connectionTimeout;
    }

    public void setConnectionTimeout(Duration connectionTimeout) {
        this.connectionTimeout = connectionTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    public Duration getWriteTimeout() {
        return writeTimeout;
    }

    public void setWriteTimeout(Duration writeTimeout) {
        this.writeTimeout = writeTimeout;
    }

    private static Set<String> normalizeContentTypes(Collection<String> contentTypes) {
        if (contentTypes == null) {
            return new LinkedHashSet<>();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String contentType : contentTypes) {
            if (contentType != null && !contentType.isBlank()) {
                normalized.add(contentType.trim().toLowerCase(Locale.ROOT));
            }
        }
        return normalized;
    }
}
