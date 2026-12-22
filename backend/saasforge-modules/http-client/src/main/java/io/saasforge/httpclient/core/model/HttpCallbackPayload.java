package io.saasforge.httpclient.core.model;

import io.saasforge.common.json.LongValueContract;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class HttpCallbackPayload {
    public static final String JOB_TYPE = "http-callback";
    public static final String BIZ_TYPE = "http_endpoint_profile";
    private HttpCallbackPayload() { }

    public static Map<String, Object> encode(HttpCallRequest request, Long sessionId) {
        return Map.of("profileId", request.profileId().toString(), "path", request.path(), "method", request.method(),
                "headers", request.headers(), "bodyBase64", Base64.getEncoder().encodeToString(request.body()),
                "maxResponseBytes", request.maxResponseBytes(), "responseHeaderNames", request.responseHeaderNames().stream().sorted().toList(),
                "requesterSessionId", sessionId.toString());
    }

    public static HttpCallRequest request(Map<String, Object> payload) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (!(payload.get("headers") instanceof Map<?, ?> raw)) throw invalid();
        raw.forEach((key, value) -> headers.put(text(key), text(value)));
        if (!(payload.get("maxResponseBytes") instanceof Number limit)
                || !(payload.get("responseHeaderNames") instanceof List<?> names)) throw invalid();
        Set<String> responseHeaders = names.stream().map(HttpCallbackPayload::text).collect(Collectors.toUnmodifiableSet());
        return new HttpCallRequest(LongValueContract.positiveString(payload.get("profileId"), "profileId"),
                text(payload.get("path")), text(payload.get("method")), headers,
                Base64.getDecoder().decode(text(payload.get("bodyBase64"))), limit.intValue(), responseHeaders);
    }

    private static String text(Object value) {
        if (value instanceof String text) return text;
        throw invalid();
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("HTTP_CALLBACK_REQUEST_INVALID"); }
}
