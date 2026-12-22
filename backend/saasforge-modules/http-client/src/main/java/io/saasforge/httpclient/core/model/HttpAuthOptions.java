package io.saasforge.httpclient.core.model;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Public protocol configuration only. Secret material is never accepted in these options. */
public record HttpAuthOptions(String apiKeyHeader, String signingKeyId, List<String> signedComponents,
        String awsRegion, String awsService) {
    public HttpAuthOptions {
        if (apiKeyHeader != null && (apiKeyHeader.length() > 128 || !apiKeyHeader.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                || Set.of("HOST", "CONTENT-LENGTH", "TRANSFER-ENCODING", "CONNECTION", "PROXY-CONNECTION", "UPGRADE",
                        "TE", "TRAILER", "KEEP-ALIVE", "COOKIE", "SET-COOKIE", "PROXY-AUTHORIZATION")
                        .contains(apiKeyHeader.toUpperCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("HTTP_API_KEY_HEADER_INVALID");
        }
        if (signingKeyId != null && (signingKeyId.isBlank() || signingKeyId.length() > 128
                || !signingKeyId.matches("[A-Za-z0-9._:/-]+"))) {
            throw new IllegalArgumentException("HTTP_SIGNING_KEY_ID_INVALID");
        }
        signedComponents = signedComponents == null ? List.of() : List.copyOf(signedComponents);
        if (signedComponents.size() != signedComponents.stream().distinct().count()
                || !Set.of("@method", "@authority", "@target-uri", "content-digest", "content-type").containsAll(signedComponents)) {
            throw new IllegalArgumentException("HTTP_SIGNED_COMPONENTS_INVALID");
        }
        if (awsRegion != null && !awsRegion.matches("[a-z0-9-]{1,64}")
                || awsService != null && !awsService.matches("[a-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("HTTP_AWS_TARGET_INVALID");
        }
    }

    public static HttpAuthOptions empty() { return new HttpAuthOptions(null, null, List.of(), null, null); }
    public String effectiveApiKeyHeader() { return apiKeyHeader == null ? "X-Api-Key" : apiKeyHeader; }

    public void validateFor(HttpAuthType type) {
        if (apiKeyHeader != null && type != HttpAuthType.API_KEY
                || (signingKeyId != null || !signedComponents.isEmpty()) && type != HttpAuthType.HTTP_MESSAGE_SIGNATURE
                || (awsRegion != null || awsService != null) && type != HttpAuthType.AWS_SIGV4) {
            throw new IllegalArgumentException("HTTP_AUTH_OPTIONS_MISMATCH");
        }
        if (type == HttpAuthType.HTTP_MESSAGE_SIGNATURE && (signingKeyId == null || signedComponents.isEmpty())
                || type == HttpAuthType.AWS_SIGV4 && (awsRegion == null || awsService == null)) {
            throw new IllegalArgumentException("HTTP_AUTH_OPTIONS_REQUIRED");
        }
    }
}
