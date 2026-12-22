package io.saasforge.ocr.autoconfigure;

import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider;
import io.saasforge.ocr.adapter.provider.local.LocalOcrProvider;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrNativeCredentials.Selection;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "saasforge.ocr")
public class OcrProperties {

    private boolean enabled;
    private String provider;
    private Duration requestTimeout = Duration.ofSeconds(30);
    private int maxAttempts = 3;
    private Aliyun aliyun = new Aliyun();
    private Tencent tencent = new Tencent();
    private Volcengine volcengine = new Volcengine();
    private Huawei huawei = new Huawei();
    private Local local = new Local();
    private CustomHttp customHttp = new CustomHttp();
    private UrlCredentials urlCredentials = new UrlCredentials();
    private java.util.List<Profile> profiles = java.util.List.of();

    public java.util.List<Profile> getProfiles() { return profiles; }
    public void setProfiles(java.util.List<Profile> profiles) { this.profiles = profiles == null ? java.util.List.of() : java.util.List.copyOf(profiles); }

    public static class Profile {
        private Long sourceAppId;
        private String code;
        private String version;
        private String providerCode;
        private Map<String, String> options = Map.of();
        private boolean active = true;
        public Long getSourceAppId() { return sourceAppId; }
        public void setSourceAppId(Long value) { sourceAppId = value; }
        public String getCode() { return code; }
        public void setCode(String value) { code = value; }
        public String getVersion() { return version; }
        public void setVersion(String value) { version = value; }
        public String getProviderCode() { return providerCode; }
        public void setProviderCode(String value) { providerCode = value; }
        public Map<String, String> getOptions() { return options; }
        public void setOptions(Map<String, String> value) { options = value == null ? Map.of() : Map.copyOf(value); }
        public boolean isActive() { return active; }
        public void setActive(boolean value) { active = value; }
    }

    public void validate() {
        validateCommon();
        if (!enabled) {
            return;
        }
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("OCR provider is required when enabled");
        }
        validateProvider(provider);
    }

    void validateProvider(String providerCode) {
        validateCommon();
        switch (providerCode.trim().toLowerCase(Locale.ROOT)) {
            case "aliyun" -> {
                if (aliyun != null && aliyun.managedEnabled) {
                    if (!blank(aliyun.accessKeyId) || !blank(aliyun.accessKeySecret)) {
                        throw new IllegalArgumentException("Legacy Aliyun OCR material cannot be used in managed mode");
                    }
                    aliyun.managedTarget();
                    break;
                }
                if (aliyun == null || blank(aliyun.accessKeyId) || blank(aliyun.accessKeySecret) || blank(aliyun.endpoint)) {
                    throw new IllegalArgumentException("Aliyun OCR credentials and endpoint are required");
                }
            }
            case "tencent" -> {
                if (tencent != null && tencent.managedEnabled) {
                    if (!blank(tencent.secretId) || !blank(tencent.secretKey)) {
                        throw new IllegalArgumentException("Legacy Tencent OCR material cannot be used in managed mode");
                    }
                    tencent.managedTarget();
                    break;
                }
                if (tencent == null || blank(tencent.secretId) || blank(tencent.secretKey) || blank(tencent.region)) {
                    throw new IllegalArgumentException("Tencent OCR credentials and region are required");
                }
            }
            case "volcengine" -> {
                if (volcengine != null && volcengine.managedEnabled) {
                    if (!blank(volcengine.accessKeyId) || !blank(volcengine.secretAccessKey) || !blank(volcengine.sessionToken)) {
                        throw new IllegalArgumentException("Legacy Volcengine OCR material cannot be used in managed mode");
                    }
                    volcengine.managedTarget();
                    break;
                }
                if (volcengine == null || blank(volcengine.accessKeyId) || blank(volcengine.secretAccessKey)
                        || blank(volcengine.region) || !volcengine.region.matches("[a-z0-9-]+")) {
                    throw new IllegalArgumentException("Volcengine OCR credentials and region are required");
                }
                URI endpoint;
                try {
                    endpoint = URI.create(volcengine.endpoint);
                } catch (IllegalArgumentException | NullPointerException invalid) {
                    throw new IllegalArgumentException("Volcengine OCR endpoint must be an absolute HTTPS origin");
                }
                boolean loopback = "http".equalsIgnoreCase(endpoint.getScheme())
                        && ("127.0.0.1".equals(endpoint.getHost()) || "localhost".equalsIgnoreCase(endpoint.getHost()));
                if (endpoint.getHost() == null || !("https".equalsIgnoreCase(endpoint.getScheme()) || loopback)
                        || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                        || !(endpoint.getRawPath().isEmpty() || endpoint.getRawPath().equals("/"))) {
                    throw new IllegalArgumentException("Volcengine OCR endpoint must be an absolute HTTPS origin");
                }
            }
            case "huawei" -> {
                if (huawei != null && huawei.managedEnabled) {
                    if (!blank(huawei.accessKeyId) || !blank(huawei.secretAccessKey) || !blank(huawei.sessionToken)) {
                        throw new IllegalArgumentException("Legacy Huawei OCR material cannot be used in managed mode");
                    }
                    huawei.managedTarget();
                    if (huawei.textOperation == null) throw new IllegalArgumentException("Huawei OCR textOperation is required");
                    break;
                }
                if (huawei == null || blank(huawei.accessKeyId) || blank(huawei.secretAccessKey)
                        || blank(huawei.projectId) || !huawei.projectId.matches("[A-Za-z0-9_-]+") || huawei.textOperation == null) {
                    throw new IllegalArgumentException("Huawei OCR credentials, projectId and textOperation are required");
                }
                nativeEndpoint(huawei.endpoint, true, false);
            }
            case "local" -> {
                if (local == null || blank(local.endpoint) || local.protocol == null || local.sourceAllowedHosts.isEmpty()) {
                    throw new IllegalArgumentException("Local OCR endpoint, protocol and sourceAllowedHosts are required");
                }
                nativeEndpoint(local.endpoint, false, true);
                if (local.maximumSourceBytes < 1 || local.maximumSourceBytes > 10L * 1024 * 1024) {
                    throw new IllegalArgumentException("Local OCR maximumSourceBytes must be between 1 byte and 10 MiB");
                }
                for (String host : local.sourceAllowedHosts) {
                    try {
                        var uri = URI.create("https://" + host);
                        if (blank(host) || !host.equals(uri.getHost()) || uri.getRawUserInfo() != null
                                || uri.getPort() != -1 || !uri.getRawPath().isEmpty()) throw new IllegalArgumentException();
                    } catch (IllegalArgumentException failure) {
                        throw new IllegalArgumentException("Local OCR sourceAllowedHosts must contain exact host names without ports or paths");
                    }
                }
                local.downloadPolicy();
            }
            case "custom-http" -> {
                if (customHttp == null || blank(customHttp.baseUrl)) {
                    throw new IllegalArgumentException("Custom HTTP OCR baseUrl is required");
                }
                URI endpoint;
                try {
                    endpoint = URI.create(customHttp.baseUrl);
                } catch (IllegalArgumentException invalid) {
                    throw new IllegalArgumentException("Custom HTTP OCR baseUrl must be an absolute HTTP URL");
                }
                if (endpoint.getHost() == null || !("http".equalsIgnoreCase(endpoint.getScheme())
                        || "https".equalsIgnoreCase(endpoint.getScheme()))) {
                    throw new IllegalArgumentException("Custom HTTP OCR baseUrl must be an absolute HTTP URL");
                }
                if (customHttp.authMode == null || (customHttp.authMode == CustomHttp.AuthMode.AUTHENTICATED) != (customHttp.providerId != null)) {
                    throw new IllegalArgumentException("Custom HTTP OCR authentication mode and Provider reference must agree");
                }
            }
            default -> throw new IllegalArgumentException("Unsupported OCR provider");
        }
    }

    private static URI nativeEndpoint(String value, boolean originOnly, boolean allowHttp) {
        try {
            URI uri = URI.create(value);
            boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost());
            if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()) && (allowHttp || loopback))
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535
                    || originOnly && !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) throw new IllegalArgumentException();
            return uri;
        } catch (IllegalArgumentException | NullPointerException failure) {
            throw new IllegalArgumentException("OCR native endpoint has an unsupported protocol, authority or path");
        }
    }

    void validateCommon() {
        if (!enabled) {
            return;
        }
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("OCR requestTimeout must be positive");
        }
        if (requestTimeout.compareTo(Duration.ofMillis(Integer.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("OCR requestTimeout exceeds the supported SDK duration");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("OCR maxAttempts must be at least 1");
        }
    }

    int requestTimeoutMillis() {
        long millis = requestTimeout.toMillis();
        return Math.toIntExact(requestTimeout.minusMillis(millis).isZero() ? millis : millis + 1);
    }

    int requestTimeoutSeconds() {
        return Math.toIntExact((requestTimeoutMillis() + 999L) / 1000);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Aliyun getAliyun() {
        return aliyun;
    }

    public void setAliyun(Aliyun aliyun) {
        this.aliyun = aliyun;
    }

    public Tencent getTencent() {
        return tencent;
    }

    public void setTencent(Tencent tencent) {
        this.tencent = tencent;
    }

    public Volcengine getVolcengine() { return volcengine; }
    public void setVolcengine(Volcengine volcengine) { this.volcengine = volcengine; }

    public Huawei getHuawei() { return huawei; }
    public void setHuawei(Huawei huawei) { this.huawei = huawei; }
    public Local getLocal() { return local; }
    public void setLocal(Local local) { this.local = local; }

    public CustomHttp getCustomHttp() {
        return customHttp;
    }

    public void setCustomHttp(CustomHttp customHttp) {
        this.customHttp = customHttp;
    }

    public UrlCredentials getUrlCredentials() { return urlCredentials; }
    public void setUrlCredentials(UrlCredentials urlCredentials) {
        this.urlCredentials = urlCredentials == null ? new UrlCredentials() : urlCredentials;
    }

    public static class UrlCredentials {
        private String activeKeyVersion;
        private Map<String, String> keysByVersion = Map.of();

        public String getActiveKeyVersion() { return activeKeyVersion; }
        public void setActiveKeyVersion(String activeKeyVersion) { this.activeKeyVersion = activeKeyVersion; }
        public Map<String, String> getKeysByVersion() { return keysByVersion; }
        public void setKeysByVersion(Map<String, String> keysByVersion) {
            this.keysByVersion = keysByVersion == null ? Map.of() : Map.copyOf(keysByVersion);
        }

        public AesGcmCredentialCipher credentialCipher() {
            if (blank(activeKeyVersion) && keysByVersion.isEmpty()) {
                return null;
            }
            Map<String, byte[]> decoded = new LinkedHashMap<>();
            try {
                if (blank(activeKeyVersion) || !keysByVersion.containsKey(activeKeyVersion)) {
                    throw new IllegalArgumentException();
                }
                for (var entry : keysByVersion.entrySet()) {
                    if (blank(entry.getKey()) || !entry.getKey().equals(entry.getKey().trim()) || blank(entry.getValue())) {
                        throw new IllegalArgumentException();
                    }
                    byte[] key = Base64.getDecoder().decode(entry.getValue());
                    decoded.put(entry.getKey(), key);
                    if (key.length != 32) {
                        throw new IllegalArgumentException();
                    }
                }
                return new AesGcmCredentialCipher(decoded, activeKeyVersion, new SecureRandom());
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("OCR URL credential keyring must contain an active version and Base64-encoded 32-byte keys");
            } finally {
                decoded.values().forEach(key -> Arrays.fill(key, (byte) 0));
            }
        }
    }

    public static class Aliyun {

        private String endpoint = "ocr-api.cn-hangzhou.aliyuncs.com";
        private String region = "cn-hangzhou";
        private boolean managedEnabled;
        private Long providerId;
        private long providerRevision = 1;
        private String accessKeyId;
        private String accessKeySecret;

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public boolean isManagedEnabled() { return managedEnabled; }
        public void setManagedEnabled(boolean managedEnabled) { this.managedEnabled = managedEnabled; }
        public String getAccessKeyId() { return accessKeyId; }
        public void setAccessKeyId(String accessKeyId) { this.accessKeyId = accessKeyId; }
        public String getAccessKeySecret() { return accessKeySecret; }
        public void setAccessKeySecret(String accessKeySecret) { this.accessKeySecret = accessKeySecret; }

        public Long getProviderId() { return providerId; }
        public void setProviderId(Long providerId) { this.providerId = providerId; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long providerRevision) { this.providerRevision = providerRevision; }

        Target managedTarget() {
            var selection = providerId == null ? null : new io.saasforge.ocr.port.OcrNativeCredentials.Selection(providerId, providerRevision);
            return new Target(CloudVendor.ALIYUN, nativeSdkOrigin(endpoint), region, selection);
        }
    }

    public static class Tencent {

        private String secretId;
        private String secretKey;
        private String region = "ap-hongkong";
        private String endpoint = "ocr.tencentcloudapi.com";
        private boolean managedEnabled;
        private Long providerId;
        private long providerRevision = 1;

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public boolean isManagedEnabled() { return managedEnabled; }
        public void setManagedEnabled(boolean managedEnabled) { this.managedEnabled = managedEnabled; }
        public String getSecretId() { return secretId; }
        public void setSecretId(String secretId) { this.secretId = secretId; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }

        public Long getProviderId() { return providerId; }
        public void setProviderId(Long providerId) { this.providerId = providerId; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long providerRevision) { this.providerRevision = providerRevision; }

        Target managedTarget() {
            var selection = providerId == null ? null : new io.saasforge.ocr.port.OcrNativeCredentials.Selection(providerId, providerRevision);
            return new Target(CloudVendor.TENCENT, nativeSdkOrigin(endpoint), region, selection);
        }
    }

    private static URI nativeSdkOrigin(String endpoint) {
        if (blank(endpoint)) throw new IllegalArgumentException("OCR_NATIVE_TARGET_INVALID");
        return URI.create(endpoint.contains("://") ? endpoint : "https://" + endpoint);
    }

    public static class CustomHttp {
        public enum AuthMode { ANONYMOUS, AUTHENTICATED }

        private String baseUrl;
        private AuthMode authMode;
        private Long providerId;
        private long providerRevision = 1;

        public AuthMode getAuthMode() { return authMode; }
        public void setAuthMode(AuthMode mode) { authMode = mode; }

        public io.saasforge.common.http.ProviderHttpCredentials.Selection managedSelection() {
            if (authMode != AuthMode.AUTHENTICATED) throw new io.saasforge.common.http.ProviderHttpCredentials.Denied();
            return new io.saasforge.common.http.ProviderHttpCredentials.Selection(providerId, providerRevision,
                    io.saasforge.common.http.ProviderHttpCredentials.Protocol.CUSTOM_OCR, "custom-http", URI.create(baseUrl));
        }

        public Long getProviderId() { return providerId; }
        public void setProviderId(Long value) { providerId = value; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long value) { providerRevision = value; }

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    }

    public static class Volcengine {
        private String endpoint = "https://visual.volcengineapi.com";
        private String region = "cn-north-1";
        private String accessKeyId;
        private String secretAccessKey;
        private String sessionToken;
        private boolean managedEnabled;
        private Long providerId;
        private long providerRevision = 1;

        public boolean isManagedEnabled() { return managedEnabled; }
        public void setManagedEnabled(boolean managedEnabled) { this.managedEnabled = managedEnabled; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public String getAccessKeyId() { return accessKeyId; }
        public void setAccessKeyId(String accessKeyId) { this.accessKeyId = accessKeyId; }
        public String getSecretAccessKey() { return secretAccessKey; }
        public void setSecretAccessKey(String secretAccessKey) { this.secretAccessKey = secretAccessKey; }
        public String getSessionToken() { return sessionToken; }
        public void setSessionToken(String sessionToken) { this.sessionToken = sessionToken; }

        public Long getProviderId() { return providerId; }
        public void setProviderId(Long providerId) { this.providerId = providerId; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long providerRevision) { this.providerRevision = providerRevision; }

        Target managedTarget() {
            var selection = providerId == null ? null : new Selection(providerId, providerRevision);
            return new Target(CloudVendor.VOLCENGINE, nativeSdkOrigin(endpoint), region, selection);
        }
    }

    public static class Huawei {
        private String endpoint = "https://ocr.cn-north-4.myhuaweicloud.com";
        private String region = "cn-north-4";
        private String projectId;
        private String accessKeyId;
        private String secretAccessKey;
        private String sessionToken;
        private boolean managedEnabled;
        private Long providerId;
        private long providerRevision = 1;
        private HuaweiOcrProvider.TextOperation textOperation = HuaweiOcrProvider.TextOperation.GENERAL_TEXT;
        private boolean singleOrientationMode;
        private boolean eraseSeal = true;
        public boolean isManagedEnabled() { return managedEnabled; }
        public void setManagedEnabled(boolean managedEnabled) { this.managedEnabled = managedEnabled; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public String getProjectId() { return projectId; }
        public void setProjectId(String projectId) { this.projectId = projectId; }
        public String getAccessKeyId() { return accessKeyId; }
        public void setAccessKeyId(String accessKeyId) { this.accessKeyId = accessKeyId; }
        public String getSecretAccessKey() { return secretAccessKey; }
        public void setSecretAccessKey(String secretAccessKey) { this.secretAccessKey = secretAccessKey; }
        public String getSessionToken() { return sessionToken; }
        public void setSessionToken(String sessionToken) { this.sessionToken = sessionToken; }
        public HuaweiOcrProvider.TextOperation getTextOperation() { return textOperation; }
        public void setTextOperation(HuaweiOcrProvider.TextOperation textOperation) { this.textOperation = textOperation; }
        public boolean isSingleOrientationMode() { return singleOrientationMode; }
        public void setSingleOrientationMode(boolean value) { this.singleOrientationMode = value; }
        public boolean isEraseSeal() { return eraseSeal; }
        public void setEraseSeal(boolean value) { this.eraseSeal = value; }

        public Long getProviderId() { return providerId; }
        public void setProviderId(Long providerId) { this.providerId = providerId; }
        public long getProviderRevision() { return providerRevision; }
        public void setProviderRevision(long providerRevision) { this.providerRevision = providerRevision; }

        Target managedTarget() {
            var selection = providerId == null ? null : new Selection(providerId, providerRevision);
            var options = OcrNativeCredentials.huaweiOptionsDigest(textOperation.name(), singleOrientationMode, eraseSeal);
            return new Target(CloudVendor.HUAWEI, nativeSdkOrigin(endpoint), region, projectId, selection, options);
        }
    }

    public static class Local {
        private String endpoint;
        private String authorization;
        private LocalOcrProvider.Protocol protocol = LocalOcrProvider.Protocol.BASE64_FORM;
        private Set<String> sourceAllowedHosts = Set.of();
        private boolean allowPrivateSources;
        private long maximumSourceBytes = 10L * 1024 * 1024;
        private Duration sourceTimeout = Duration.ofSeconds(30);
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String value) { endpoint = value; }
        public String getAuthorization() { return authorization; }
        public void setAuthorization(String value) { authorization = value; }
        public LocalOcrProvider.Protocol getProtocol() { return protocol; }
        public void setProtocol(LocalOcrProvider.Protocol value) { protocol = value; }
        public Set<String> getSourceAllowedHosts() { return sourceAllowedHosts; }
        public void setSourceAllowedHosts(Set<String> value) { sourceAllowedHosts = value == null ? Set.of() : Set.copyOf(value); }
        public boolean isAllowPrivateSources() { return allowPrivateSources; }
        public void setAllowPrivateSources(boolean value) { allowPrivateSources = value; }
        public long getMaximumSourceBytes() { return maximumSourceBytes; }
        public void setMaximumSourceBytes(long value) { maximumSourceBytes = value; }
        public Duration getSourceTimeout() { return sourceTimeout; }
        public void setSourceTimeout(Duration value) { sourceTimeout = value; }
        HttpFileContentDownloader.Policy downloadPolicy() {
            return new HttpFileContentDownloader.Policy(sourceAllowedHosts, maximumSourceBytes, sourceTimeout, 3, allowPrivateSources);
        }
    }

}
