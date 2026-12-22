package io.saasforge.retention.port;

import io.saasforge.retention.core.RetentionCleanupContext;

import java.time.Instant;
import java.util.Set;

public interface RetentionHoldLookup {

    Set<Long> heldResourceIds(
            RetentionCleanupContext context,
            String targetCode,
            Set<Long> resourceIds,
            Instant now
    );
}
