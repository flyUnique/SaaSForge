package io.saasforge.fileparsing.adapter.region;

import java.net.URI;
import java.time.Duration;
import java.util.Set;

/** Server-only App-scoped registration. Never accepted from a parsing Profile or request. */
public record HttpRegionService(Long appId, String code, String version, URI endpoint, String bearerToken,
        Duration connectTimeout, Duration requestTimeout, int maximumRequestBytes, int maximumResponseBytes) {
    public HttpRegionService {
        if (appId == null || appId < 1 || code == null || !code.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")
                || version == null || !version.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,31}") || endpoint == null
                || !Set.of("http", "https").contains(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !timeout(connectTimeout, 30) || !timeout(requestTimeout, 60)
                || maximumRequestBytes < 1 || maximumRequestBytes > 32 * 1024 * 1024
                || maximumResponseBytes < 1 || maximumResponseBytes > 2 * 1024 * 1024
                || bearerToken != null && (bearerToken.isBlank() || bearerToken.length() > 4096 || bearerToken.chars().anyMatch(c -> c < 33 || c > 126))) {
            throw new IllegalArgumentException("invalid scoped region service registration");
        }
    }
    private static boolean timeout(Duration duration, int ceilingSeconds) {
        return duration != null && duration.compareTo(Duration.ofMillis(1)) >= 0 && duration.compareTo(Duration.ofSeconds(ceilingSeconds)) <= 0;
    }
    @Override public String toString() { return "HttpRegionService[appId=" + appId + ", code=" + code + ", version=" + version + "]"; }
}
