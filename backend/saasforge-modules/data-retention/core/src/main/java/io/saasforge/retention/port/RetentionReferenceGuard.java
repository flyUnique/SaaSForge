package io.saasforge.retention.port;

import java.time.Instant;
import java.util.Set;

public interface RetentionReferenceGuard {

    String targetCode();

    default boolean supports(String candidateTargetCode) {
        return targetCode().equals(candidateTargetCode);
    }

    Set<Long> blockedResourceIds(Long tenantId, Set<Long> resourceIds, Instant now);
}
