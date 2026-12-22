package io.saasforge.app.workflow.http;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.core.model.HttpEndpointProfileStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.math.BigDecimal;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

record WorkflowHttpRequest(Long profileId, String method, String path, String pathInput,
                           Map<String, String> headers, Object body, boolean bodyConfigured, String bodyInput, int timeoutSeconds) {

    static final String CONFIG_INVALID = "WORKFLOW_HTTP_CONFIG_INVALID";
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> KEYS = Set.of("profileId", "method", "path", "pathInput", "headers", "body",
            "bodyInput", "timeoutSeconds");
    private static final WorkflowTemplateContentHasher JSON = new WorkflowTemplateContentHasher();

    static WorkflowHttpRequest parse(Map<String, Object> nodeConfig) {
        var config = configuration(nodeConfig);
        var profileId = LongValueContract.positiveString(config.get("profileId"), "profileId");
        var method = text(config.get("method"), 8);
        if (!METHODS.contains(method)) { throw invalid(); }
        String path = config.containsKey("path") ? path(config.get("path")) : null;
        String pathInput = inputName(config.get("pathInput"));
        String bodyInput = inputName(config.get("bodyInput"));
        Object body = config.get("body");
        boolean bodyConfigured = config.containsKey("body");
        requireNoGetBody(config);
        if ((path == null) == (pathInput == null) || bodyConfigured && bodyInput != null) { throw invalid(); }
        if (bodyConfigured) { bodyBytes(body); }
        if (!(config.get("timeoutSeconds") instanceof Number seconds)) { throw invalid(); }
        int timeout = new BigDecimal(seconds.toString()).intValueExact();
        if (timeout < 1 || timeout > 300) { throw invalid(); }
        return new WorkflowHttpRequest(profileId, method, path, pathInput, headers(config), body, bodyConfigured, bodyInput, timeout);
    }

    static void validateDraftSafety(Map<String, Object> nodeConfig, Function<Long, HttpEndpointProfile> profileLookup) {
        if (nodeConfig.isEmpty()) { return; }
        var config = configuration(nodeConfig);
        var headers = headers(config);
        requireNoGetBody(config);
        if (!headers.isEmpty()) {
            var profileId = LongValueContract.positiveString(config.get("profileId"), "profileId");
            rejectAuthenticationHeader(profileLookup.apply(profileId), headers);
        }
        if (config.containsKey("path") && !"".equals(config.get("path"))) { path(config.get("path")); }
    }

    private static void requireNoGetBody(Map<?, ?> config) {
        if ("GET".equals(config.get("method")) && (config.containsKey("body") || config.containsKey("bodyInput"))) {
            throw invalid();
        }
    }

    private static Map<?, ?> configuration(Map<String, Object> nodeConfig) {
        if (!(nodeConfig.get("http") instanceof Map<?, ?> config) || !KEYS.containsAll(config.keySet())
                || !nodeConfig.keySet().equals(Set.of("http"))) {
            throw invalid();
        }
        return config;
    }

    private static Map<String, String> headers(Map<?, ?> config) {
        if (!config.containsKey("headers")) { return Map.of(); }
        if (!(config.get("headers") instanceof Map<?, ?> raw) || raw.size() > 32) { throw invalid(); }
        Map<String, String> headers = new LinkedHashMap<>();
        raw.forEach((name, value) -> {
            var header = text(name, 128).toLowerCase(Locale.ROOT);
            if (!header.matches("[!#$%&'*+.^_`|~0-9a-z-]+") || HttpEndpointProfile.isSensitivePayloadHeader(header)
                    || "set-cookie".equals(header) || !(value instanceof String content) || content.length() > 4096
                    || content.chars().anyMatch(Character::isISOControl) || headers.putIfAbsent(header, content) != null) {
                throw invalid();
            }
        });
        return Map.copyOf(headers);
    }

    void validateProfile(HttpEndpointProfile profile) {
        if (profile.status() != HttpEndpointProfileStatus.ACTIVE || !profile.allowedMethods().contains(method)
                || !headers.keySet().stream().allMatch(key -> profile.allowedHeaderNames().contains(key.toUpperCase(Locale.ROOT)))) {
            throw invalid();
        }
        rejectAuthenticationHeader(profile, headers);
        if (path != null) { profile.validateTarget(path, method, headers); }
    }

    private static void rejectAuthenticationHeader(HttpEndpointProfile profile, Map<String, String> headers) {
        if (profile.authType() == HttpAuthType.API_KEY
                && headers.containsKey(profile.authentication().options().effectiveApiKeyHeader().toLowerCase(Locale.ROOT))) {
            throw invalid();
        }
    }

    HttpCallRequest resolve(Map<String, Object> inputs) {
        return new HttpCallRequest(profileId, pathInput == null ? path : path(requiredInput(inputs, pathInput)), method,
                headers, bodyConfigured || bodyInput != null
                        ? bodyBytes(bodyInput == null ? body : requiredInput(inputs, bodyInput)) : new byte[0],
                HttpCallRequest.DEFAULT_RESPONSE_BYTES, Set.of());
    }

    static String digest(HttpCallRequest request) {
        return JSON.canonicalJsonDigest(Map.of("profileId", request.profileId().toString(), "path", request.path(),
                "method", request.method(), "headers", request.headers(), "bodyDigest", Sha256Digests.bytes(request.body())));
    }

    private static Object requiredInput(Map<String, Object> inputs, String name) {
        Object value = inputs;
        for (String segment : name.split("\\.")) {
            if (!(value instanceof Map<?, ?> parent) || !parent.containsKey(segment)) { throw invalid(); }
            value = parent.get(segment);
        }
        return value;
    }

    private static byte[] bodyBytes(Object body) {
        var bytes = JSON.canonicalJsonBytes(body);
        if (bytes.length > HttpCallRequest.MAX_REQUEST_BYTES) { throw invalid(); }
        return bytes;
    }

    private static String path(Object value) {
        String path = text(value, 2048);
        URI uri = URI.create(path);
        if (!path.startsWith("/") || path.startsWith("//") || uri.isAbsolute() || uri.getRawFragment() != null) {
            throw invalid();
        }
        return path;
    }

    private static String inputName(Object value) {
        if (value == null) { return null; }
        String name = text(value, 128);
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*){0,7}")) { throw invalid(); }
        return name;
    }

    private static String text(Object value, int limit) {
        if (value instanceof String text && !text.isBlank() && text.length() <= limit
                && text.chars().noneMatch(Character::isISOControl)) {
            return text;
        }
        throw invalid();
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException(CONFIG_INVALID); }
}
