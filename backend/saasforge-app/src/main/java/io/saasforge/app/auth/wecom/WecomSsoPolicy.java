package io.saasforge.app.auth.wecom;

import io.saasforge.app.auth.external.ExternalLoginPolicy;
import io.saasforge.app.auth.external.ExternalLoginUris;
import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class WecomSsoPolicy implements ExternalLoginPolicy {
    private static final String LOGIN_ENDPOINT = "https://open.work.weixin.qq.com/wwopen/sso/qrConnect";
    private static final String API_ENDPOINT = "https://qyapi.weixin.qq.com/cgi-bin";
    private final Long appId;
    private final Long tenantId;
    private final String tenantCode;
    private final String loginEntryCode;
    private final String clientCode;
    private final DirectorySourceKey sourceKey;
    private final URI callbackBaseUri;
    private final URI frontendCallbackUri;
    private final String corpId;
    private final String agentId;
    private final String clientSecret;

    public WecomSsoPolicy(Long appId, Long tenantId, String tenantCode, String loginEntryCode, String clientCode, DirectorySourceKey sourceKey,
            URI callbackBaseUri, URI frontendCallbackUri, String corpId, String agentId, String clientSecret) {
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("Registered SSO App required");
        }
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("Tenant-scoped SSO binding required");
        }
        this.appId = appId;
        this.tenantId = tenantId;
        this.tenantCode = text(tenantCode, 100);
        this.loginEntryCode = text(loginEntryCode, 128);
        this.clientCode = text(clientCode, 96);
        this.sourceKey = Objects.requireNonNull(sourceKey);
        this.callbackBaseUri = ExternalLoginUris.endpoint(callbackBaseUri, false);
        this.frontendCallbackUri = ExternalLoginUris.endpoint(frontendCallbackUri, false);
        if (!this.callbackBaseUri.getPath().endsWith("/")
                || !this.frontendCallbackUri.getPath().endsWith("/login/external/wecom/callback")) {
            throw new IllegalArgumentException("Enterprise WeChat callback paths are invalid");
        }
        this.corpId = text(corpId, 128);
        this.agentId = text(agentId, 64);
        this.clientSecret = text(clientSecret, 512);
    }


    @Override public String providerCode() { return "wecom"; }
    @Override public Long appId() { return appId; }
    @Override public Long tenantId() { return tenantId; }
    @Override public String tenantCode() { return tenantCode; }
    @Override public String loginEntryCode() { return loginEntryCode; }
    @Override public String clientCode() { return clientCode; }
    @Override public DirectorySourceKey sourceKey() { return sourceKey; }
    @Override public URI callbackBaseUri() { return callbackBaseUri; }
    @Override public URI frontendCallbackUri() { return frontendCallbackUri; }
    public String corpId() { return corpId; }
    public String agentId() { return agentId; }
    public String clientSecret() { return clientSecret; }
    public URI apiEndpoint() { return URI.create(API_ENDPOINT); }

    public URI authorizationUri(String attemptCode) {
        URI callback = callbackBaseUri.resolve("api/v1/auth/external/wecom/callback/" + attemptCode);
        return URI.create(LOGIN_ENDPOINT + "?appid=" + encoded(corpId) + "&agentid=" + encoded(agentId)
                + "&redirect_uri=" + encoded(callback.toASCIIString()) + "&state=" + encoded(attemptCode));
    }

    @Override
    public String toString() { return "WecomSsoPolicy[tenantCode=" + tenantCode + ",loginEntryCode=" + loginEntryCode
            + ",clientCode=" + clientCode + ",source=" + sourceKey + "]"; }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.trim())
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid Enterprise WeChat SSO policy field");
        }
        return value;
    }

    private static String encoded(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
