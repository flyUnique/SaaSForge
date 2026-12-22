package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

@ConfigurationProperties(prefix = "saasforge.notification.sms.aliyun-wrapper")
public class AliyunWrappedSmsProperties {

    private boolean enabled;
    private String providerCode = "aliyun-wrapper-sms";
    private String endpoint;
    private String apiCode = "959";
    private Long resourceId = 2026110919000001L;
    private long policyRevision = 1;
    private MetadataScope ownerScope = MetadataScope.GLOBAL;
    private Long ownerAppId;
    private Long globalResourceId = 2026110919000002L;
    private long globalPolicyRevision = 1;
    private MetadataScope globalOwnerScope = MetadataScope.GLOBAL;
    private Long globalOwnerAppId;
    private Duration requestTimeout = Duration.ofSeconds(10);
    private boolean globalEnabled;
    private String globalProviderCode = "aliyun-global-sms";
    private String globalEndpoint;
    private String globalApiCode = "960";
    private String globalFrom;
    private String globalSmsType = "NOTIFY";
    private String globalRegion;
    private String globalEndpointOverride;
    private Long globalValidityPeriod;
    private String globalChannelId;

    public void validate() {
        if (!enabled) {
            return;
        }
        requireText(providerCode, "Aliyun wrapper SMS providerCode must not be blank when enabled");
        requireText(endpoint, "Aliyun wrapper SMS endpoint must not be blank when enabled");
        requireText(apiCode, "Aliyun wrapper SMS apiCode must not be blank when enabled");
        if (requestTimeout == null || requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("WRAPPED_SMS_TIMEOUT_INVALID");
        }
        route(false);
        if (globalEnabled) {
            requireText(globalProviderCode, "Aliyun global SMS providerCode must not be blank when enabled");
            requireText(globalEndpoint, "Aliyun global SMS endpoint must not be blank when enabled");
            requireText(globalApiCode, "Aliyun global SMS apiCode must not be blank when enabled");
            requireText(globalFrom, "Aliyun global SMS from must not be blank when enabled");
            requireText(globalSmsType, "Aliyun global SMS type must not be blank when enabled");
            requireText(globalRegion, "Aliyun global SMS region must not be blank when enabled");
            requireText(globalEndpointOverride, "Aliyun global SMS endpointOverride must not be blank when enabled");
            route(true);
            if (resourceId.equals(globalResourceId)) throw new IllegalArgumentException("WRAPPED_SMS_PROVIDER_IDENTITY_DUPLICATE");
        }
    }

    public URI endpointUri() {
        try {
            return URI.create(endpoint);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Aliyun wrapper SMS endpoint must be a valid URI");
        }
    }

    public URI globalEndpointUri() {
        try {
            return URI.create(globalEndpoint);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Aliyun global SMS endpoint must be a valid URI");
        }
    }

    public AliyunWrappedSmsRoute route(boolean global) {
        String route = global ? AliyunWrappedSmsRoute.GLOBAL_ROUTE : AliyunWrappedSmsRoute.DOMESTIC_ROUTE;
        Long id = global ? getGlobalResourceId() : getResourceId();
        long revision = global ? getGlobalPolicyRevision() : getPolicyRevision();
        var scope = global ? getGlobalOwnerScope() : getOwnerScope();
        var appId = global ? getGlobalOwnerAppId() : getOwnerAppId();
        if (id == null || id <= 0 || revision <= 0 || (scope != MetadataScope.APP && scope != MetadataScope.GLOBAL)) {
            throw new IllegalArgumentException("WRAPPED_SMS_PROVIDER_IDENTITY_INVALID");
        }
        var owner = new MetadataOwner(scope, appId, null);
        var endpoint = global ? globalEndpointUri() : endpointUri();
        String providerCode = global ? getGlobalProviderCode() : getProviderCode();
        String apiCode = global ? getGlobalApiCode() : getApiCode();
        String digest = Sha256Digests.framed(route, id.toString(), Long.toString(revision), scope.name(),
                Objects.toString(appId, ""), providerCode, endpointIdentity(endpoint), apiCode,
                getRequestTimeout().toString(), global ? getGlobalFrom() : "",
                global ? getGlobalSmsType() : "", global ? getGlobalRegion() : "",
                global ? getGlobalEndpointOverride() : "",
                global ? Objects.toString(getGlobalValidityPeriod(), "") : "",
                global ? Objects.toString(getGlobalChannelId(), "") : "");
        return new AliyunWrappedSmsRoute(id, revision, owner, route, providerCode, endpoint, apiCode, digest);
    }

    static String endpointIdentity(URI endpoint) {
        String origin = HttpsOrigins.canonical(endpoint);
        String path = endpoint.getRawPath();
        if (!endpoint.normalize().equals(endpoint)) throw new IllegalArgumentException("WRAPPED_SMS_ENDPOINT_INVALID");
        return origin + (path == null || path.isEmpty() ? "/" : path)
                + (endpoint.getRawQuery() == null ? "" : "?" + endpoint.getRawQuery());
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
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

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getApiCode() {
        return apiCode;
    }

    public void setApiCode(String apiCode) {
        this.apiCode = apiCode;
    }

    public Long getResourceId() { return resourceId; }

    public void setResourceId(Long resourceId) { this.resourceId = resourceId; }

    public long getPolicyRevision() { return policyRevision; }

    public void setPolicyRevision(long policyRevision) { this.policyRevision = policyRevision; }

    public MetadataScope getOwnerScope() { return ownerScope; }

    public void setOwnerScope(MetadataScope ownerScope) { this.ownerScope = ownerScope; }

    public Long getOwnerAppId() { return ownerAppId; }

    public void setOwnerAppId(Long ownerAppId) { this.ownerAppId = ownerAppId; }

    public Long getGlobalResourceId() { return globalResourceId; }

    public void setGlobalResourceId(Long globalResourceId) { this.globalResourceId = globalResourceId; }

    public long getGlobalPolicyRevision() { return globalPolicyRevision; }

    public void setGlobalPolicyRevision(long globalPolicyRevision) { this.globalPolicyRevision = globalPolicyRevision; }

    public MetadataScope getGlobalOwnerScope() { return globalOwnerScope; }

    public void setGlobalOwnerScope(MetadataScope globalOwnerScope) { this.globalOwnerScope = globalOwnerScope; }

    public Long getGlobalOwnerAppId() { return globalOwnerAppId; }

    public void setGlobalOwnerAppId(Long globalOwnerAppId) { this.globalOwnerAppId = globalOwnerAppId; }

    public Duration getRequestTimeout() {
        return requestTimeout == null ? Duration.ofSeconds(10) : requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public boolean isGlobalEnabled() {
        return globalEnabled;
    }

    public void setGlobalEnabled(boolean globalEnabled) {
        this.globalEnabled = globalEnabled;
    }

    public String getGlobalProviderCode() {
        return globalProviderCode;
    }

    public void setGlobalProviderCode(String globalProviderCode) {
        this.globalProviderCode = globalProviderCode;
    }

    public String getGlobalEndpoint() {
        return globalEndpoint;
    }

    public void setGlobalEndpoint(String globalEndpoint) {
        this.globalEndpoint = globalEndpoint;
    }

    public String getGlobalApiCode() {
        return globalApiCode;
    }

    public void setGlobalApiCode(String globalApiCode) {
        this.globalApiCode = globalApiCode;
    }

    public String getGlobalFrom() {
        return globalFrom;
    }

    public void setGlobalFrom(String globalFrom) {
        this.globalFrom = globalFrom;
    }

    public String getGlobalSmsType() {
        return globalSmsType;
    }

    public void setGlobalSmsType(String globalSmsType) {
        this.globalSmsType = globalSmsType;
    }

    public String getGlobalRegion() {
        return globalRegion;
    }

    public void setGlobalRegion(String globalRegion) {
        this.globalRegion = globalRegion;
    }

    public String getGlobalEndpointOverride() {
        return globalEndpointOverride;
    }

    public void setGlobalEndpointOverride(String globalEndpointOverride) {
        this.globalEndpointOverride = globalEndpointOverride;
    }

    public Long getGlobalValidityPeriod() {
        return globalValidityPeriod;
    }

    public void setGlobalValidityPeriod(Long globalValidityPeriod) {
        this.globalValidityPeriod = globalValidityPeriod;
    }

    public String getGlobalChannelId() {
        return globalChannelId;
    }

    public void setGlobalChannelId(String globalChannelId) {
        this.globalChannelId = globalChannelId;
    }
}
