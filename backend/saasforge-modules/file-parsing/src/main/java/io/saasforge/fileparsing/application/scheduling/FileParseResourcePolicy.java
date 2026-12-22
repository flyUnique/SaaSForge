package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.common.crypto.Sha256Digests;
import java.time.Duration;
import java.util.Set;

/** Server registered resolved provider/profile/credential-resource coordinates; no secret material. */
public record FileParseResourcePolicy(boolean global, Set<Long> allowedAppIds, String resourceKey,
        int concurrency, int tenantConcurrency, int admissionsPerWindow, Duration window, Duration releaseGrace, long generation) {
    public FileParseResourcePolicy(boolean global, Set<Long> allowedAppIds, String resourceKey,
            int concurrency, int tenantConcurrency, int admissionsPerWindow, Duration window, Duration releaseGrace) {
        this(global, allowedAppIds, resourceKey, concurrency, tenantConcurrency, admissionsPerWindow, window, releaseGrace, 1);
    }
    public FileParseResourcePolicy {
        allowedAppIds = Set.copyOf(allowedAppIds);
        if (generation < 1 || resourceKey == null || !resourceKey.matches("[a-zA-Z0-9:._-]{1,200}")
                || concurrency < 1 || concurrency > 1000 || tenantConcurrency < 1 || tenantConcurrency > concurrency
                || admissionsPerWindow < 1 || admissionsPerWindow > 100000
                || window == null || window.compareTo(Duration.ofSeconds(1)) < 0 || window.compareTo(Duration.ofHours(1)) > 0
                || releaseGrace == null || releaseGrace.isNegative() || releaseGrace.compareTo(Duration.ofMinutes(5)) > 0
                || global && allowedAppIds.isEmpty() || !global && !allowedAppIds.isEmpty()
                || allowedAppIds.stream().anyMatch(app -> app < 1)) {
            throw new IllegalArgumentException("invalid resource policy");
        }
    }
    public void authorize(Long appId) {
        if (global && !allowedAppIds.contains(appId)) throw new SecurityException("FILE_PARSE_GLOBAL_RESOURCE_DENIED");
    }
    public String digest() {
        return Sha256Digests.framed(Boolean.toString(global), allowedAppIds.stream().sorted().toList().toString(), resourceKey,
                Integer.toString(concurrency), Integer.toString(tenantConcurrency), Integer.toString(admissionsPerWindow),
                window.toString(), releaseGrace.toString());
    }
}
