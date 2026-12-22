package io.saasforge.httpclient.core.model;

import java.util.Map;
import java.util.Set;

public record HttpCallRequest(Long profileId, String path, String method, Map<String,String> headers,
        byte[] body, int maxResponseBytes, Set<String> responseHeaderNames) {
    public static final int DEFAULT_RESPONSE_BYTES = 1024 * 1024;
    public static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    public HttpCallRequest(Long profileId, String path, String method, Map<String,String> headers, byte[] body) {
        this(profileId,path,method,headers,body,DEFAULT_RESPONSE_BYTES,Set.of("content-type"));
    }
    public HttpCallRequest {
        if (profileId == null || profileId <= 0 || path == null || method == null || headers == null || body == null
                || body.length > MAX_REQUEST_BYTES || maxResponseBytes <= 0 || maxResponseBytes > MAX_RESPONSE_BYTES)
            throw new IllegalArgumentException("HTTP_REQUEST_INVALID");
        headers = Map.copyOf(headers); body = body.clone(); responseHeaderNames = Set.copyOf(responseHeaderNames);
    }
    @Override public byte[] body() { return body.clone(); }
    @Override public String toString() { return "HttpCallRequest[profileId=" + profileId + ", content=REDACTED]"; }
}
