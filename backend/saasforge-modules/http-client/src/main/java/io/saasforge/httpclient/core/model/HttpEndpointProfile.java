package io.saasforge.httpclient.core.model;

import java.net.URI;
import io.saasforge.common.http.PublicNetworkAddress;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class HttpEndpointProfile {

    private static final Set<String> SENSITIVE_PAYLOAD_HEADER_NAMES = Set.of(
            "AUTHORIZATION",
            "COOKIE",
            "PROXY-AUTHORIZATION",
            "X-API-KEY",
            "X-AUTH-TOKEN",
            "X-CSRF-TOKEN",
            "HOST",
            "CONTENT-LENGTH",
            "TRANSFER-ENCODING",
            "CONNECTION", "PROXY-CONNECTION", "UPGRADE", "TE", "TRAILER", "KEEP-ALIVE"
    );

    private final Long id;
    private final Long appId;
    private final Long tenantId;
    private final String profileCode;
    private String profileName;
    private URI baseUrl;
    private List<String> allowedPathPatterns;
    private Set<String> allowedMethods;
    private Set<String> allowedHeaderNames;
    private boolean allowPrivateNetwork;
    private HttpAuthType authType;
    private HttpAuthenticationBinding authentication;
    private Duration timeout;
    private HttpEndpointProfileStatus status;
    private final Instant createdAt;
    private Instant updatedAt;
    private long versionNo;
    private final Long createdBy;
    private Long updatedBy;

    private HttpEndpointProfile(
            Long id,
            Long appId,
            Long tenantId,
            String profileCode,
            String profileName,
            URI baseUrl,
            List<String> allowedPathPatterns,
            Set<String> allowedMethods,
            Set<String> allowedHeaderNames,
            boolean allowPrivateNetwork,
            HttpAuthType authType,
            HttpAuthenticationBinding authentication,
            Duration timeout,
            HttpEndpointProfileStatus status,
            Instant createdAt,
            Instant updatedAt,
            long versionNo, Long createdBy, Long updatedBy
    ) {
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(300)) > 0 || timeout.toMillis() < 1000) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        this.id = positive(id, "id");
        this.appId = positive(appId, "appId");
        this.tenantId = positive(tenantId, "tenantId");
        this.profileCode = boundedText(profileCode, "profileCode", 128);
        this.profileName = boundedText(profileName, "profileName", 128);
        this.baseUrl = required(baseUrl, "baseUrl");
        this.allowedPathPatterns = normalizePathPatterns(allowedPathPatterns);
        this.allowedMethods = normalizeRequiredMethods(allowedMethods);
        this.allowedHeaderNames = normalizeHeaderSet(allowedHeaderNames);
        this.allowPrivateNetwork = allowPrivateNetwork;
        this.authType = required(authType, "authType");
        this.authentication = authentication == null ? HttpAuthenticationBinding.empty() : authentication;
        this.authentication.validateFor(authType);
        this.timeout = timeout;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.versionNo = versionNo;
        this.createdBy = createdBy;
        this.updatedBy = updatedBy;
        validateBaseUrl();
    }

    public static HttpEndpointProfile create(
            Long id,
            Long appId,
            Long tenantId,
            String profileCode,
            String profileName,
            URI baseUrl,
            List<String> allowedPathPatterns,
            Set<String> allowedMethods,
            Set<String> allowedHeaderNames,
            boolean allowPrivateNetwork,
            HttpAuthType authType,
            HttpAuthenticationBinding authentication,
            Duration timeout,
            Instant now, Long actorId
    ) {
        requireMaintainer(actorId);
        return rehydrate(
                id,
                appId,
                tenantId,
                profileCode,
                profileName,
                baseUrl,
                allowedPathPatterns,
                allowedMethods,
                allowedHeaderNames,
                allowPrivateNetwork,
                authType,
                authentication,
                timeout,
                HttpEndpointProfileStatus.ACTIVE,
                now,
                now,
                0, actorId, actorId
        );
    }

    public static HttpEndpointProfile rehydrate(
            Long id,
            Long appId,
            Long tenantId,
            String profileCode,
            String profileName,
            URI baseUrl,
            List<String> allowedPathPatterns,
            Set<String> allowedMethods,
            Set<String> allowedHeaderNames,
            boolean allowPrivateNetwork,
            HttpAuthType authType,
            HttpAuthenticationBinding authentication,
            Duration timeout,
            HttpEndpointProfileStatus status,
            Instant createdAt,
            Instant updatedAt,
            long versionNo, Long createdBy, Long updatedBy
    ) {
        return new HttpEndpointProfile(
                id,
                appId,
                tenantId,
                profileCode,
                profileName,
                baseUrl,
                allowedPathPatterns,
                allowedMethods,
                allowedHeaderNames,
                allowPrivateNetwork,
                authType,
                authentication,
                timeout,
                status,
                createdAt,
                updatedAt,
                versionNo, createdBy, updatedBy
        );
    }

    public void validateTarget(String path, String method, Map<String, String> headers) {
        if (status != HttpEndpointProfileStatus.ACTIVE) {
            throw new IllegalArgumentException("http profile is not active");
        }
        validateBaseUrl();
        TargetPath targetPath = normalizeTargetPath(path);
        if (!allowedPathPatterns.stream().anyMatch(pattern -> matches(pattern, targetPath.path()))) {
            throw new IllegalArgumentException("path is not allowed by http profile");
        }
        String normalizedMethod = requireText(method, "method").toUpperCase(Locale.ROOT);
        if (!allowedMethods.contains(normalizedMethod)) {
            throw new IllegalArgumentException("method is not allowed by http profile");
        }
        Objects.requireNonNull(headers, "headers must not be null").keySet().stream()
                .map(HttpEndpointProfile::normalizeHeaderName)
                .filter(name -> !allowedHeaderNames.contains(name))
                .findFirst()
                .ifPresent(name -> {
                    throw new IllegalArgumentException("header is not allowed by http profile");
                });
    }

    public URI resolveTargetUri(String path) {
        TargetPath target = normalizeTargetPath(path);
        String basePath = baseUrl.getRawPath();
        if (basePath == null || "/".equals(basePath)) basePath = "";
        if (basePath.endsWith("/")) basePath = basePath.substring(0, basePath.length()-1);
        String origin = baseUrl.getScheme() + "://" + baseUrl.getRawAuthority();
        return URI.create(origin + basePath + target.rawPath() + (target.query() == null ? "" : "?" + target.query()));
    }

    public void updateDetails(
            String profileName,
            URI baseUrl,
            List<String> allowedPathPatterns,
            Set<String> allowedMethods,
            Set<String> allowedHeaderNames,
            boolean allowPrivateNetwork,
            HttpAuthType authType,
            HttpAuthenticationBinding authentication,
            Duration timeout,
            Instant now, Long actorId
    ) {
        requireMaintainer(actorId);
        var before = details();
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(300)) > 0 || timeout.toMillis() < 1000) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.profileName = boundedText(profileName, "profileName", 128);
        this.baseUrl = required(baseUrl, "baseUrl");
        this.allowedPathPatterns = normalizePathPatterns(allowedPathPatterns);
        this.allowedMethods = normalizeRequiredMethods(allowedMethods);
        this.allowedHeaderNames = normalizeHeaderSet(allowedHeaderNames);
        this.allowPrivateNetwork = allowPrivateNetwork;
        this.authType = required(authType, "authType");
        this.authentication = authentication == null ? HttpAuthenticationBinding.empty() : authentication;
        this.authentication.validateFor(authType);
        this.timeout = timeout;
        validateBaseUrl();
        if (!before.equals(details())) touch(now, actorId);
    }

    public void activate(Instant now, Long actorId) {
        requireMaintainer(actorId);
        if (this.status == HttpEndpointProfileStatus.ACTIVE) return;
        this.status = HttpEndpointProfileStatus.ACTIVE;
        validateBaseUrl();
        touch(now, actorId);
    }

    public void disable(Instant now, Long actorId) {
        requireMaintainer(actorId);
        if (this.status == HttpEndpointProfileStatus.DISABLED) return;
        this.status = HttpEndpointProfileStatus.DISABLED;
        touch(now, actorId);
    }

    private void touch(Instant now, Long actorId) {
        requireMaintainer(actorId);
        this.updatedBy = actorId;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
        this.versionNo++;
    }

    private void validateBaseUrl() {
        if (baseUrl.toString().length() > 512) throw new IllegalArgumentException("baseUrl is too long");
        String scheme = baseUrl.getScheme();
        if (!"https".equalsIgnoreCase(scheme)) {
            throw new IllegalArgumentException("http profile baseUrl must use https");
        }
        if (baseUrl.getHost() == null || baseUrl.getHost().isBlank()) {
            throw new IllegalArgumentException("http profile baseUrl host is required");
        }
        if (baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null) {
            throw new IllegalArgumentException("http profile baseUrl must not contain userinfo, query or fragment");
        }
        if (!baseUrl.normalize().equals(baseUrl)) throw new IllegalArgumentException("base path traversal is forbidden");
        if (baseUrl.getRawPath() != null && !baseUrl.getRawPath().isEmpty()) normalizeTargetPath(baseUrl.getRawPath());
        String host = baseUrl.getHost();
        if (!allowPrivateNetwork && isPrivateHost(host)) {
            throw new IllegalArgumentException("private network host is not allowed");
        }
    }

    private static boolean matches(String pattern, String path) {
        String regex = Pattern.quote(pattern).replace("*", "\\E.*\\Q");
        return path.matches(regex);
    }

    private static boolean isPrivateHost(String host) {
        if (host == null || host.isBlank()) {
            return true;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.equals("localhost") || normalized.endsWith(".localhost")) return true;
        // Only parse syntactic literals here. DNS names are checked after bounded resolution.
        if (!normalized.contains(":") && !normalized.matches("[0-9]+(?:\\.[0-9]+){3}")) return false;
        try {
            return !PublicNetworkAddress.isPublicAddress(InetAddress.getByName(normalized));
        } catch (UnknownHostException invalid) {
            throw new IllegalArgumentException("invalid IP literal");
        }
    }

    private static Set<String> normalizeHeaderSet(Set<String> values) {
        return required(values, "allowedHeaderNames").stream()
                .map(HttpEndpointProfile::normalizeHeaderName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static Set<String> normalizeRequiredMethods(Set<String> values) {
        Set<String> normalized = required(values, "allowedMethods").stream()
                .map(value -> requireText(value, "allowedMethods"))
                .map(value -> value.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE").containsAll(normalized)) throw new IllegalArgumentException("unsupported method");
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("allowedMethods must not be empty");
        }
        return normalized;
    }

    private static TargetPath normalizeTargetPath(String path) {
        String value = requireText(path, "path").trim();
        if (containsLineBreak(value)) {
            throw new IllegalArgumentException("path must not contain line breaks");
        }
        URI parsed;
        try {
            parsed = URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("path must be a valid uri path", ex);
        }
        if (parsed.isAbsolute() || parsed.getRawAuthority() != null || value.startsWith("//")) {
            throw new IllegalArgumentException("path must be an in-origin absolute path");
        }
        if (parsed.getRawFragment() != null) {
            throw new IllegalArgumentException("path must not contain fragment");
        }
        String parsedPath = parsed.getPath();
        if (parsedPath == null || !parsedPath.startsWith("/")) {
            throw new IllegalArgumentException("path must start with /");
        }
        String rawPath = parsed.getRawPath();
        String lowerRaw = rawPath.toLowerCase(Locale.ROOT);
        if (lowerRaw.contains("%25") || lowerRaw.contains("%2f") || lowerRaw.contains("%5c")
                || parsedPath.chars().anyMatch(c -> c < 32 || c == 127) || parsedPath.indexOf('\\') >= 0 || java.util.Arrays.stream(parsedPath.split("/", -1)).anyMatch(HttpEndpointProfile::ambiguousSegment))
            throw new IllegalArgumentException("path traversal is forbidden");
        String normalizedPath = parsedPath;
        if (normalizedPath == null || normalizedPath.isBlank() || !normalizedPath.startsWith("/")) {
            throw new IllegalArgumentException("path must be an in-origin absolute path");
        }
        return new TargetPath(normalizedPath, parsed.getRawPath(), parsed.getRawQuery());
    }

    private static boolean ambiguousSegment(String segment) {
        String pathPart = segment.split(";", 2)[0];
        return pathPart.equals(".") || pathPart.equals("..");
    }

    private static <T> T required(T value, String field) {
        if (value == null) throw new IllegalArgumentException(field + " is required");
        return value;
    }

    private static String boundedText(String value, String field, int limit) {
        String text = requireText(value, field);
        if (text.length() > limit) throw new IllegalArgumentException(field + " is too long");
        return text;
    }

    private static String normalizeHeaderName(String value) {
        String name = requireText(value, "header name").trim().toUpperCase(Locale.ROOT);
        if (!name.matches("[!#$%&' *+.^_`|~0-9A-Z-]+".replace(" ", ""))) {
            throw new IllegalArgumentException("header name is invalid");
        }
        if (isSensitivePayloadHeader(name)) {
            throw new IllegalArgumentException("sensitive header is not allowed by http profile");
        }
        return name;
    }

    public static boolean isSensitivePayloadHeader(String name) {
        return SENSITIVE_PAYLOAD_HEADER_NAMES.contains(name.toUpperCase(Locale.ROOT));
    }

    private static boolean containsLineBreak(String value) {
        return value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
    }

    private static List<String> normalizePathPatterns(List<String> values) {
        List<String> patterns = required(values, "allowedPathPatterns").stream()
                .map(value -> requireText(value, "allowedPathPatterns"))
                .toList();
        if (patterns.isEmpty()) {
            throw new IllegalArgumentException("allowedPathPatterns must not be empty");
        }
        return List.copyOf(patterns);
    }

    private static String requireText(String value) {
        return requireText(value, "value");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }

    private record TargetPath(String path, String rawPath, String query) {
    }

    private List<Object> details() {
        return List.of(profileName, baseUrl, allowedPathPatterns, allowedMethods, allowedHeaderNames,
                allowPrivateNetwork, authType, Objects.toString(authentication, ""), timeout);
    }

    private static Long positive(Long value, String field) {
        if (value == null || value <= 0) throw new IllegalArgumentException(field + " must be positive");
        return value;
    }

    public static void requireMaintainer(Long actorId) { positive(actorId, "maintainer"); }
    public Long createdBy() { return createdBy; }
    public Long updatedBy() { return updatedBy; }

    public Long id() {
        return id;
    }

    public Long appId() {
        return appId;
    }

    public Long tenantId() {
        return tenantId;
    }

    public String profileCode() {
        return profileCode;
    }

    public String profileName() {
        return profileName;
    }

    public URI baseUrl() {
        return baseUrl;
    }

    public List<String> allowedPathPatterns() {
        return allowedPathPatterns;
    }

    public Set<String> allowedMethods() {
        return allowedMethods;
    }

    public Set<String> allowedHeaderNames() {
        return allowedHeaderNames;
    }

    public boolean allowPrivateNetwork() {
        return allowPrivateNetwork;
    }

    public HttpAuthType authType() {
        return authType;
    }

    public HttpAuthenticationBinding authentication() {
        return authentication;
    }

    public Duration timeout() {
        return timeout;
    }

    public HttpEndpointProfileStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
