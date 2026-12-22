package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.external.ExternalLoginPolicy;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import java.net.URI;
import java.util.Objects;

/** Server-owned directory binding and redirect policy; JWT claims do not select their scope. */
public final class DingtalkSsoPolicy implements ExternalLoginPolicy {
    private final Long appId;
    private final Long tenantId;
    private final String tenantCode;
    private final String loginEntryCode;
    private final String clientCode;
    private final DirectorySourceKey sourceKey;
    private final URI scanPageUri;
    private final URI callbackBaseUri;
    private final URI frontendCallbackUri;
    private final String channel;
    private final String externalAppId;
    public DingtalkSsoPolicy(Long appId, Long tenantId, String tenantCode, String loginEntryCode, String clientCode,
            DirectorySourceKey sourceKey,
            URI scanPageUri, URI callbackBaseUri, URI frontendCallbackUri, String channel, String externalAppId) {
        if (appId == null || appId <= 0) { throw new IllegalArgumentException("Registered SSO App required"); }
        if (tenantId == null || tenantId <= 0) { throw new IllegalArgumentException("Tenant-scoped SSO binding required"); }
        this.appId = appId; this.tenantId = tenantId; this.tenantCode = text(tenantCode, 100);
        this.loginEntryCode = text(loginEntryCode, 128); this.clientCode = text(clientCode, 96); this.sourceKey = Objects.requireNonNull(sourceKey);
        this.scanPageUri = DingtalkSsoUris.endpoint(scanPageUri, true);
        this.callbackBaseUri = DingtalkSsoUris.endpoint(callbackBaseUri, false);
        this.frontendCallbackUri = DingtalkSsoUris.endpoint(frontendCallbackUri, false);
        if (!callbackBaseUri.getPath().endsWith("/") || !frontendCallbackUri.getPath().endsWith("/login/external/dingtalk/callback")) {
            throw new IllegalArgumentException("SSO callback paths must match the registered endpoints");
        }
        this.channel = text(channel, 64); this.externalAppId = text(externalAppId, 128);
    }
    @Override public String providerCode() { return "dingtalk"; }
    @Override public Long appId() { return appId; }
    @Override public Long tenantId() { return tenantId; }
    @Override public String tenantCode() { return tenantCode; }
    @Override public String loginEntryCode() { return loginEntryCode; }
    @Override public String clientCode() { return clientCode; }
    @Override public DirectorySourceKey sourceKey() { return sourceKey; }
    public URI scanPageUri() { return scanPageUri; }
    @Override public URI callbackBaseUri() { return callbackBaseUri; }
    @Override public URI frontendCallbackUri() { return frontendCallbackUri; }
    public String channel() { return channel; }
    public String externalAppId() { return externalAppId; }
    public String toString() { return "DingtalkSsoPolicy[tenantCode=" + tenantCode + ",loginEntryCode=" + loginEntryCode
            + ",clientCode=" + clientCode + ",source=" + sourceKey + "]"; }
    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.trim())
                || value.codePoints().anyMatch(Character::isISOControl)) { throw new IllegalArgumentException("Invalid SSO policy field"); }
        return value;
    }
}
